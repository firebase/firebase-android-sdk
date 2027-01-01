/*
 * Copyright 2025 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.firebase.ai.type

import android.Manifest.permission.RECORD_AUDIO
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.os.StrictMode
import android.os.StrictMode.ThreadPolicy
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.content.ContextCompat
import com.google.firebase.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.common.JSON
import com.google.firebase.ai.common.util.CancelledCoroutineScope
import com.google.firebase.ai.common.util.accumulateUntil
import com.google.firebase.ai.common.util.childSupervisorJob
import com.google.firebase.annotations.concurrent.Blocking
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel.Factory.UNLIMITED
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** Represents a live WebSocket session capable of streaming content to and from the server. */
@PublicPreviewAPI
@OptIn(ExperimentalSerializationApi::class)
public class LiveSession
internal constructor(
  @kotlin.jvm.Volatile private var session: DefaultClientWebSocketSession,
  @Blocking private val blockingDispatcher: CoroutineContext,
  @kotlin.jvm.Volatile private var audioHelper: AudioHelper? = null,
  private val firebaseApp: FirebaseApp,
  private val connectionFactory:
    (suspend (SessionResumptionConfig?) -> DefaultClientWebSocketSession)? =
    null,
  private val hasFunction: ((FunctionCallPart) -> Boolean)? = null,
  private val executeFunction: (suspend (FunctionCallPart) -> FunctionResponsePart)? = null,
) {
  /**
   * Coroutine scope that we batch data on for network related behavior.
   *
   * Makes it easy to stop all the work with [stopAudioConversation] by just cancelling the scope.
   */
  private var networkScope = CancelledCoroutineScope

  /**
   * Coroutine scope that we batch data on for audio recording and playback.
   *
   * Separate from [networkScope] to ensure interchanging of dispatchers doesn't cause any deadlocks
   * or issues.
   *
   * Makes it easy to stop all the work with [stopAudioConversation] by just cancelling the scope.
   */
  private var audioScope = CancelledCoroutineScope

  /**
   * Handles an exception thrown by a coroutine in [networkScope] or [audioScope], for example
   * because the server sent a message that couldn't be processed.
   *
   * Both scopes use a [kotlinx.coroutines.SupervisorJob], so the exception doesn't fail the
   * coroutine that called [startAudioConversation], which would crash the app if that coroutine has
   * no exception handler. Instead, the exception is logged and the conversation is stopped.
   */
  private val audioConversationExceptionHandler = CoroutineExceptionHandler { _, throwable ->
    Log.e(TAG, "Stopping the audio conversation because of an unexpected error.", throwable)
    stopAudioConversation()
  }

  /**
   * Playback audio data sent from the model.
   *
   * Effectively, this is what the model is saying.
   */
  private val playBackQueue = ConcurrentLinkedQueue<ByteArray>()

  /**
   * Toggled whenever [receive] and [stopReceiving] are called.
   *
   * Used to ensure only one flow is consuming the playback at once.
   */
  private val startedReceiving = AtomicBoolean(false)

  /**
   * Starts an audio conversation with the model, which can only be stopped using
   * [stopAudioConversation] or [close].
   *
   * @param functionCallHandler A callback function that is invoked whenever the model receives a
   *   function call. The [FunctionResponsePart] that the callback function returns will be
   *   automatically sent to the model.
   */
  @RequiresPermission(RECORD_AUDIO)
  public suspend fun startAudioConversation(
    functionCallHandler: ((FunctionCallPart) -> FunctionResponsePart)? = null
  ) {
    startAudioConversation(
      functionCallHandler = functionCallHandler,
      transcriptHandler = null,
      goAwayHandler = null,
      enableInterruptions = false,
    )
  }

  /**
   * Starts an audio conversation with the model, which can only be stopped using
   * [stopAudioConversation] or [close].
   *
   * @param functionCallHandler A callback function that is invoked whenever the model receives a
   *   function call. The [FunctionResponsePart] that the callback function returns will be
   *   automatically sent to the model.
   * @param enableInterruptions If enabled, allows the user to speak over or interrupt the model's
   *   ongoing reply.
   *
   * **WARNING**: The user interruption feature relies on device-specific support, and may not be
   * consistently available.
   */
  @RequiresPermission(RECORD_AUDIO)
  public suspend fun startAudioConversation(
    functionCallHandler: ((FunctionCallPart) -> FunctionResponsePart)? = null,
    enableInterruptions: Boolean = false,
  ) {
    startAudioConversation(
      functionCallHandler = functionCallHandler,
      transcriptHandler = null,
      goAwayHandler = null,
      enableInterruptions = enableInterruptions,
    )
  }

  /**
   * Starts an audio conversation with the model, which can only be stopped using
   * [stopAudioConversation] or [close].
   *
   * @param functionCallHandler A callback function that is invoked whenever the model receives a
   *   function call. The [FunctionResponsePart] that the callback function returns will be
   *   automatically sent to the model.
   * @param transcriptHandler A callback function that is invoked whenever the model receives a
   *   transcript. The first [Transcription] object is the input transcription, and the second is
   *   the output transcription.
   * @param enableInterruptions If enabled, allows the user to speak over or interrupt the model's
   *   ongoing reply.
   *
   * **WARNING**: The user interruption feature relies on device-specific support, and may not be
   * consistently available.
   */
  @RequiresPermission(RECORD_AUDIO)
  public suspend fun startAudioConversation(
    functionCallHandler: ((FunctionCallPart) -> FunctionResponsePart)? = null,
    transcriptHandler: ((Transcription?, Transcription?) -> Unit)? = null,
    enableInterruptions: Boolean = false,
  ) {
    startAudioConversation(
      liveAudioConversationConfig {
        this.functionCallHandler = functionCallHandler
        this.transcriptHandler = transcriptHandler
        this.goAwayHandler = null
        this.enableInterruptions = enableInterruptions
      }
    )
  }

  /**
   * Starts an audio conversation with the model, which can only be stopped using
   * [stopAudioConversation] or [close].
   *
   * @param functionCallHandler A callback function that is invoked whenever the model receives a
   *   function call. The [FunctionResponsePart] that the callback function returns will be
   *   automatically sent to the model.
   * @param transcriptHandler A callback function that is invoked whenever the model receives a
   *   transcript. The first [Transcription] object is the input transcription, and the second is
   *   the output transcription.
   * @param goAwayHandler A callback function that is invoked when the server initiates a disconnect
   *   via a [LiveServerGoAway] message. This allows the application to handle server-initiated
   *   session termination gracefully.
   * @param enableInterruptions If enabled, allows the user to speak over or interrupt the model's
   *   ongoing reply.
   *
   * **WARNING**: The user interruption feature relies on device-specific support, and may not be
   * consistently available.
   */
  @RequiresPermission(RECORD_AUDIO)
  public suspend fun startAudioConversation(
    functionCallHandler: ((FunctionCallPart) -> FunctionResponsePart)? = null,
    transcriptHandler: ((Transcription?, Transcription?) -> Unit)? = null,
    goAwayHandler: ((LiveServerGoAway) -> Unit)? = null,
    enableInterruptions: Boolean = false,
  ) {
    startAudioConversation(
      liveAudioConversationConfig {
        this.functionCallHandler = functionCallHandler
        this.transcriptHandler = transcriptHandler
        this.goAwayHandler = goAwayHandler
        this.enableInterruptions = enableInterruptions
      }
    )
  }

  /**
   * Starts an audio conversation with the model, which can only be stopped using
   * [stopAudioConversation] or [close].
   *
   * @param liveAudioConversationConfig A [LiveAudioConversationConfig] provided by the user to
   *   control the various aspects of the conversation.
   */
  @RequiresPermission(RECORD_AUDIO)
  public suspend fun startAudioConversation(
    liveAudioConversationConfig: LiveAudioConversationConfig
  ) {

    val context = firebaseApp.applicationContext
    if (
      ContextCompat.checkSelfPermission(context, RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
    ) {
      throw PermissionMissingException("Audio access not provided by the user")
    }

    FirebaseAIException.catchAsync {
      if (networkScope.isActive || audioScope.isActive) {
        Log.w(
          TAG,
          "startAudioConversation called after the recording has already started. " +
            "Call stopAudioConversation to close the previous connection.",
        )
        return@catchAsync
      }
      networkScope =
        CoroutineScope(
          blockingDispatcher +
            childSupervisorJob() +
            audioConversationExceptionHandler +
            CoroutineName("LiveSession Network")
        )
      audioScope =
        CoroutineScope(
          audioDispatcher +
            childSupervisorJob() +
            audioConversationExceptionHandler +
            CoroutineName("LiveSession Audio")
        )
      audioHelper = AudioHelper.build(liveAudioConversationConfig.initializationHandler)

      recordUserAudio()
      processModelResponses(
        liveAudioConversationConfig.functionCallHandler,
        liveAudioConversationConfig.transcriptHandler,
        liveAudioConversationConfig.goAwayHandler,
      )
      listenForModelPlayback(liveAudioConversationConfig.enableInterruptions)
    }
  }

  /**
   * Stops the audio conversation with the model.
   *
   * This only needs to be called after a previous call to [startAudioConversation].
   *
   * If there is no audio conversation currently active, this function does nothing.
   */
  public fun stopAudioConversation() {
    FirebaseAIException.catch {
      if (!startedReceiving.getAndSet(false)) return@catch

      networkScope.cancel()
      audioScope.cancel()
      playBackQueue.clear()

      audioHelper?.release()
      audioHelper = null
    }
  }

  /** Indicates whether the underlying websocket connection is active. */
  public fun isClosed(): Boolean {
    val currentSession = session
    return !currentSession.isActive || currentSession.closeReason.isCompleted
  }

  /** Indicates whether an audio conversation is being used for this session object. */
  public fun isAudioConversationActive(): Boolean = (audioHelper != null)

  /**
   * Receives responses from the model for both streaming and standard requests.
   *
   * When using extended thinking or [LiveFunctionBehavior.NON_BLOCKING] tools, the server may emit
   * an intermediate [LiveServerContent] with [LiveServerContent.turnComplete] set to `true`
   * alongside [InteractionStatus.IN_PROGRESS] while background reasoning or asynchronous tool
   * execution continues, followed by [InteractionStatus.IDLE] when the full interaction finishes.
   *
   * Call [close] to stop receiving responses from the model.
   *
   * @return A [Flow] which will emit [LiveServerMessage] from the model.
   * @throws [SessionAlreadyReceivingException] when the session is already receiving.
   * @see stopReceiving
   */
  public fun receive(): Flow<LiveServerMessage> {
    return FirebaseAIException.catch {
      if (startedReceiving.getAndSet(true)) {
        throw SessionAlreadyReceivingException()
      }

      // TODO(b/410059569): Remove when fixed
      flow {
        while (true) {
          val currentSession = session
          val response = currentSession.incoming.tryReceive()
          if (!startedReceiving.get()) break
          if (response.isClosed) {
            if (currentSession === session) {
              break
            } else {
              delay(0)
              continue
            }
          }
          if (response.isFailure) {
            // No frame is buffered yet. delay(0) returns immediately without suspending, so wait
            // before polling again instead of spinning a thread at 100% CPU.
            delay(IDLE_POLL_INTERVAL_MS)
            continue
          }
          response
            .getOrNull()
            ?.let {
              JSON.decodeFromString<InternalLiveServerMessage>(
                it.readBytes().toString(Charsets.UTF_8)
              )
            }
            ?.let { emit(it.toPublic()) }
          // delay uses a different scheduler in the backend, so it's "stickier" in its
          // enforcement when compared to yield.
          delay(0)
        }
      }
        .onCompletion { stopAudioConversation() }
        .catch { throw FirebaseAIException.from(it) }

      // TODO(b/410059569): Add back when fixed
    }
  }

  /**
   * Stops receiving from the model.
   *
   * If this function is called during an ongoing audio conversation, the model's response will not
   * be received, and no audio will be played; the live session object will no longer receive data
   * from the server.
   *
   * To resume receiving data, you must either handle it directly using [receive], or indirectly by
   * using [startAudioConversation].
   *
   * @see close
   */
  // TODO(b/410059569): Remove when fixed
  public fun stopReceiving() {
    FirebaseAIException.catch {
      if (!startedReceiving.getAndSet(false)) return@catch

      networkScope.cancel()
      audioScope.cancel()
      playBackQueue.clear()

      audioHelper?.release()
      audioHelper = null
    }
  }

  /**
   * Sends function calling responses to the model.
   *
   * **NOTE:** If you're using [startAudioConversation], the method will handle sending function
   * responses to the model for you. You do _not_ need to call this method in that case.
   *
   * @param functionList The list of [FunctionResponsePart] instances indicating the function
   *   response from the client.
   */
  public suspend fun sendFunctionResponse(functionList: List<FunctionResponsePart>) {
    sendFrame(
      LiveClientToolResponse(functionList.map { it.toInternalFunctionResponse() }).toInternal()
    )
  }

  /**
   * Sends an audio input stream to the model, using the realtime API.
   *
   * To learn more about audio formats, and the required state they should be provided in, see the
   * docs on
   * [Supported audio formats](https://cloud.google.com/vertex-ai/generative-ai/docs/live-api#supported-audio-formats)
   *
   * @param audio Raw audio data used to update the model on the client's conversation. For best
   *   results, send 16-bit PCM audio at 24kHz.
   */
  public suspend fun sendAudioRealtime(audio: InlineData) {
    sendFrame(LiveRealtimeInput(audio = audio).toInternal())
  }

  /**
   * Sends a video frame to the model, using the realtime API.
   *
   * Instead of raw video data, the model expects individual frames of the video, sent as images.
   *
   * If your video has audio, send it separately through [sendAudioRealtime].
   *
   * For better performance, frames can also be sent at a lower rate than the video; even as low as
   * 1 frame per second.
   *
   * @param video Encoded image data extracted from a frame of the video, used to update the model
   *   on the client's conversation, with the corresponding IANA standard MIME type of the video
   *   frame data (for example, `image/png`, `image/jpeg`, and so on).
   */
  public suspend fun sendVideoRealtime(video: InlineData) {
    sendFrame(LiveRealtimeInput(video = video).toInternal())
  }

  /**
   * Sends a text input stream to the model, using the realtime API.
   *
   * @param text Text content to append to the current client's conversation.
   */
  public suspend fun sendTextRealtime(text: String) {
    sendFrame(LiveRealtimeInput(text = text).toInternal())
  }

  /**
   * Manually marks the start of user activity, using the realtime API.
   *
   * The start of user activity is effectively the start of a user's turn, but depending on the
   * configuration defined in [RealtimeInputConfig], it may not be interpreted as an interruption.
   * An example of the start of user activity could be the user speaking (not silence).
   *
   * Should be followed with a call to [sendStopActivityRealtime] after all the data has been sent
   * for the user's turn.
   *
   * Only required when automatic activity detection is disabled via [RealtimeInputConfig].
   */
  public suspend fun sendStartActivityRealtime() {
    sendFrame(LiveRealtimeInput(activityStart = true).toInternal())
  }

  /**
   * Manually marks the end of user activity, using the realtime API.
   *
   * The end of user activity is effectively the end of a user's turn, and signals that the model
   * can start sending responses.
   *
   * Should follow after a previous call to [sendStartActivityRealtime].
   *
   * Only required when automatic activity detection is disabled via [RealtimeInputConfig].
   */
  public suspend fun sendStopActivityRealtime() {
    sendFrame(LiveRealtimeInput(activityEnd = true).toInternal())
  }

  /**
   * Sends [data][Content] to the model.
   *
   * Calling this after [startAudioConversation] will play the response audio immediately.
   *
   * @param content Client [Content] to be sent to the model.
   * @param turnComplete Whether the user's input turn has finished.
   */
  @JvmOverloads
  public suspend fun send(content: Content, turnComplete: Boolean = true) {
    sendFrame(LiveClientContent(listOf(content.toInternal()), turnComplete).toInternal())
  }

  /**
   * Encodes the provided data to a JSON string and sends it over the WebSocket session.
   *
   * If an exception is thrown, it will be handled by [FirebaseAIException.catchAsync]
   *
   * @param T The type of the data to be sent, which must be serializable.
   * @param data The data object to be encoded and sent.
   */
  private suspend inline fun <reified T> sendFrame(data: T) = FirebaseAIException.catchAsync {
    val jsonString = JSON.encodeToString(data)
    session.send(Frame.Text(jsonString))
  }

  /**
   * Sends text to the model.
   *
   * Calling this after [startAudioConversation] will play the response audio immediately.
   *
   * @param text Text to be sent to the model.
   * @param turnComplete Whether the user's input turn has finished.
   */
  @JvmOverloads
  public suspend fun send(text: String, turnComplete: Boolean = true) {
    FirebaseAIException.catchAsync { send(Content.Builder().text(text).build(), turnComplete) }
  }

  /**
   * Closes the client session.
   *
   * Once a [LiveSession] is closed, it can not be reopened; you'll need to start a new
   * [LiveSession].
   *
   * @see stopReceiving
   */
  public suspend fun close() {
    FirebaseAIException.catchAsync {
      session.close()
      stopAudioConversation()
    }
  }

  /**
   * Resumes an existing live session with the server.
   *
   * This closes the current WebSocket connection and establishes a new one using the same
   * configuration (URI, headers, model, system instruction, tools, etc.) as the original session.
   *
   * @param sessionResumption The configuration for session resumption, such as the handle to the
   *   previous session state to restore.
   */
  @JvmOverloads
  public suspend fun resumeSession(sessionResumption: SessionResumptionConfig? = null) {
    if (connectionFactory == null) {
      throw IllegalStateException("resumeSession is not supported on this instance.")
    }

    val newSession = connectionFactory.invoke(sessionResumption)
    val oldSession = session
    this.session = newSession

    try {
      oldSession.close()
    } catch (e: Exception) {
      // ignore
    }
  }

  /** Listen to the user's microphone and send the data to the model. */
  private fun recordUserAudio() {
    // Buffer the recording so we can keep recording while data is sent to the server
    audioHelper
      ?.listenToRecording()
      ?.buffer(UNLIMITED)
      ?.flowOn(audioDispatcher)
      ?.accumulateUntil(MIN_BUFFER_SIZE)
      ?.onEach {
        sendAudioRealtime(InlineData(it, "audio/pcm"))
        // delay uses a different scheduler in the backend, so it's "stickier" in its enforcement
        // when compared to yield.
        delay(0)
      }
      ?.catch { throw FirebaseAIException.from(it) }
      ?.launchIn(networkScope)
  }

  /**
   * Processes responses from the model during an audio conversation.
   *
   * Audio messages are added to [playBackQueue].
   *
   * Launched asynchronously on [networkScope].
   *
   * @param functionCallHandler A callback function that is invoked whenever the server receives a
   *   function call.
   * @param transcriptHandler A callback function that is invoked whenever the server receives a
   *   transcript.
   * @param goAwayHandler A callback function that is invoked when the server initiates a
   *   disconnect.
   */
  private fun processModelResponses(
    functionCallHandler: ((FunctionCallPart) -> FunctionResponsePart)?,
    transcriptHandler: ((Transcription?, Transcription?) -> Unit)?,
    goAwayHandler: ((LiveServerGoAway) -> Unit)?,
  ) {
    receive()
      .onEach {
        when (it) {
          is LiveServerToolCall -> {
            if (it.functionCalls.isEmpty()) {
              Log.w(
                TAG,
                "The model sent a tool call request, but it was missing functions to call.",
              )
            } else if (functionCallHandler != null) {
              // It's fine to suspend here since you can't have a function call running concurrently
              // with an audio response
              sendFunctionResponse(it.functionCalls.map(functionCallHandler).toList())
            } else if (
              hasFunction != null &&
                executeFunction != null &&
                it.functionCalls.all { f -> hasFunction.invoke(f) }
            ) {
              sendFunctionResponse(
                it.functionCalls.map { call -> executeFunction.invoke(call) }.toList()
              )
            } else {
              Log.w(
                TAG,
                "Function calls were present in the response, but a functionCallHandler was not provided.",
              )
            }
          }
          is LiveServerToolCallCancellation -> {
            Log.w(
              TAG,
              "The model sent a tool cancellation request, but tool cancellation is not supported when using startAudioConversation().",
            )
          }
          is LiveServerContent -> {
            if (it.inputTranscription != null || it.outputTranscription != null) {
              transcriptHandler?.invoke(it.inputTranscription, it.outputTranscription)
            }
            if (it.interrupted) {
              playBackQueue.clear()
            } else {
              val audioParts = it.content?.parts?.filterIsInstance<InlineDataPart>().orEmpty()
              for (part in audioParts) {
                playBackQueue.add(part.inlineData)
              }
            }
          }
          is LiveServerSetupComplete -> {
            // we should only get this message when we initially `connect` in LiveGenerativeModel
            Log.w(
              TAG,
              "The model sent LiveServerSetupComplete after the connection was established.",
            )
          }
          is LiveServerGoAway -> {
            val timeLeftMsg = it.timeLeft?.let { duration -> " (time left: $duration)" } ?: ""
            Log.i(TAG, "Server initiated disconnect$timeLeftMsg")

            // Notify the application
            goAwayHandler?.invoke(it)
          }
          // TODO: Surface voice activity through a handler in LiveAudioConversationConfig.
          is LiveServerVoiceActivity -> {}
          is LiveServerUnknownMessage -> {} // Ignore. Logging happens at de-serialization time
        }
      }
      .launchIn(networkScope)
  }

  /**
   * Listens for playback data from the model and plays the audio.
   *
   * Polls [playBackQueue] for data, and calls [AudioHelper.playAudio] when data is received.
   *
   * Launched asynchronously on [networkScope].
   */
  private fun listenForModelPlayback(enableInterruptions: Boolean = false) {
    audioScope.launch {
      while (isActive) {
        val playbackData = playBackQueue.poll()
        if (playbackData == null) {
          // The model playback queue is complete, so we can continue recording
          // TODO(b/408223520): Conditionally resume when param is added
          if (!enableInterruptions) {
            audioHelper?.resumeRecording()
          }
          // delay uses a different scheduler in the backend, so it's "stickier" in its enforcement
          // when compared to yield. delay(0) returns immediately without suspending, so wait
          // before polling again instead of spinning a thread at 100% CPU.
          delay(IDLE_POLL_INTERVAL_MS)
        } else {
          /**
           * We pause the recording while the model is speaking to avoid interrupting it because of
           * no echo cancellation
           */
          // TODO(b/408223520): Conditionally pause when param is added
          if (!enableInterruptions) {
            audioHelper?.pauseRecording()
          }
          audioHelper?.playAudio(playbackData)
        }
      }
    }
  }

  /**
   * Incremental update of the current conversation delivered from the client.
   *
   * Effectively, a message from the client to the model.
   */
  internal class LiveClientContent(val turns: List<Content.Internal>, val turnComplete: Boolean) {
    @Serializable
    internal class Internal(val clientContent: LiveClientContentData) {
      @Serializable
      internal data class LiveClientContentData(
        val turns: List<Content.Internal>,
        val turnComplete: Boolean,
      )
    }

    fun toInternal() = Internal(Internal.LiveClientContentData(turns, turnComplete))
  }

  /** Client generated responses to a [LiveServerToolCall]. */
  internal class LiveClientToolResponse(
    val functionResponses: List<FunctionResponsePart.Internal.FunctionResponse>
  ) {
    @Serializable
    internal data class Internal(val toolResponse: LiveClientToolResponseData) {
      @Serializable
      internal data class LiveClientToolResponseData(
        val functionResponses: List<FunctionResponsePart.Internal.FunctionResponse>
      )
    }

    fun toInternal() = Internal(Internal.LiveClientToolResponseData(functionResponses))
  }

  /**
   * User input that is sent to the model in real time.
   *
   * End of turn is derived from user activity (for example, end of speech).
   */
  internal class LiveRealtimeInput(
    val audio: InlineData? = null,
    val video: InlineData? = null,
    val text: String? = null,
    val activityStart: Boolean = false,
    val activityEnd: Boolean = false,
  ) {
    @Serializable internal class ActivityStart

    @Serializable internal class ActivityEnd

    @Serializable
    internal class Internal(val realtimeInput: LiveRealtimeInputData) {
      @Serializable
      internal data class LiveRealtimeInputData(
        val audio: InlineData.Internal? = null,
        val video: InlineData.Internal? = null,
        val text: String? = null,
        val activityStart: ActivityStart? = null,
        val activityEnd: ActivityEnd? = null,
      )
    }

    fun toInternal() =
      Internal(
        Internal.LiveRealtimeInputData(
          audio?.toInternal(),
          video?.toInternal(),
          text,
          if (activityStart) ActivityStart() else null,
          if (activityEnd) ActivityEnd() else null,
        )
      )
  }

  private companion object {
    val TAG = LiveSession::class.java.simpleName
    val MIN_BUFFER_SIZE =
      AudioTrack.getMinBufferSize(
        24000,
        AudioFormat.CHANNEL_OUT_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
      )
    @SuppressLint("ThreadPoolCreation")
    val audioDispatcher =
      Executors.newCachedThreadPool(AudioThreadFactory()).asCoroutineDispatcher()

    /**
     * How long to wait before polling again when there is nothing to process.
     *
     * This must be positive: `delay(0)` returns immediately without suspending, so a polling loop
     * that uses it never yields its thread and can't be cancelled while it's idle.
     */
    private const val IDLE_POLL_INTERVAL_MS = 10L
  }
}

internal class AudioThreadFactory : ThreadFactory {
  private val threadCount = AtomicLong()
  private val policy: ThreadPolicy = audioPolicy()

  override fun newThread(task: Runnable?): Thread? {
    val thread = DEFAULT.newThread {
      Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
      StrictMode.setThreadPolicy(policy)
      task?.run()
    }
    thread.name = "Firebase Audio Thread #${threadCount.andIncrement}"
    return thread
  }

  companion object {
    val DEFAULT: ThreadFactory = Executors.defaultThreadFactory()

    private fun audioPolicy(): ThreadPolicy {
      val builder = ThreadPolicy.Builder().detectNetwork()

      if (BuildConfig.DEBUG) {
        builder.penaltyDeath()
      }

      return builder.penaltyLog().build()
    }
  }
}
