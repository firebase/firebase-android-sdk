/*
 * Copyright 2026 Google LLC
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

import com.google.firebase.FirebaseApp
import io.kotest.assertions.json.shouldEqualJson
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(PublicPreviewAPI::class)
class LiveSessionTest {

  @Test(timeout = 10000)
  fun testIsClosed_initiallyFalse() {
    val mockSession = mockk<DefaultClientWebSocketSession>()
    val mockFirebaseApp = mockk<FirebaseApp>()
    val incomingChannel = Channel<Frame>(Channel.UNLIMITED)
    val closeReasonDeferred = CompletableDeferred<CloseReason?>()

    val job = Job() // Active job
    every { mockSession.coroutineContext } returns EmptyCoroutineContext + job
    every { mockSession.incoming } returns incomingChannel
    every { mockSession.closeReason } returns closeReasonDeferred

    val liveSession =
      LiveSession(
        session = mockSession,
        blockingDispatcher = Dispatchers.Unconfined,
        firebaseApp = mockFirebaseApp,
      )

    liveSession.isClosed() shouldBe false
  }

  @Test(timeout = 10000)
  fun testIsClosed_afterClose_returnsTrue() {
    runBlocking {
      val mockSession = mockk<DefaultClientWebSocketSession>()
      val mockFirebaseApp = mockk<FirebaseApp>()
      val incomingChannel = Channel<Frame>(Channel.UNLIMITED)
      val outgoingChannel = Channel<Frame>(Channel.UNLIMITED)
      val closeReasonDeferred = CompletableDeferred<CloseReason?>()

      val job = Job() // Active job
      every { mockSession.coroutineContext } returns EmptyCoroutineContext + job
      every { mockSession.incoming } returns incomingChannel
      every { mockSession.outgoing } returns outgoingChannel
      every { mockSession.closeReason } returns closeReasonDeferred
      coEvery { mockSession.flush() } just runs

      // Mock send member function to delegate to outgoingChannel
      coEvery { mockSession.send(any()) } coAnswers
        {
          val frame = firstArg<Frame>()
          outgoingChannel.send(frame)
        }

      // Simulate Ktor behavior: sending close frame completes closeReason and cancels job
      val monitorJob = launch {
        for (frame in outgoingChannel) {
          if (frame is Frame.Close) {
            closeReasonDeferred.complete(CloseReason(CloseReason.Codes.NORMAL, ""))
            job.cancel()
            break
          }
        }
      }

      val liveSession =
        LiveSession(
          session = mockSession,
          blockingDispatcher = Dispatchers.Unconfined,
          firebaseApp = mockFirebaseApp,
        )

      liveSession.close()
      monitorJob.join()

      liveSession.isClosed() shouldBe true
    }
  }

  @Test(timeout = 10000)
  fun testIsClosed_serverClosedWithUnconsumedFrames_returnsTrue() {
    runBlocking {
      val mockSession = mockk<DefaultClientWebSocketSession>()
      val mockFirebaseApp = mockk<FirebaseApp>()
      val incomingChannel = Channel<Frame>(Channel.UNLIMITED)
      val closeReasonDeferred = CompletableDeferred<CloseReason?>()

      val job = Job() // Active job
      every { mockSession.coroutineContext } returns EmptyCoroutineContext + job
      every { mockSession.incoming } returns incomingChannel
      every { mockSession.closeReason } returns closeReasonDeferred

      val liveSession =
        LiveSession(
          session = mockSession,
          blockingDispatcher = Dispatchers.Unconfined,
          firebaseApp = mockFirebaseApp,
        )

      // Add some unconsumed frames to incoming channel
      incomingChannel.send(Frame.Text("hello"))

      // Simulate server close: complete closeReason, cancel job, and close channel
      closeReasonDeferred.complete(CloseReason(CloseReason.Codes.NORMAL, ""))
      job.cancel()
      incomingChannel.close()

      // The channel still has "hello" frame unconsumed, so it is not fully closed for receive yet
      incomingChannel.isClosedForReceive shouldBe false

      // But the session should be considered closed because closeReason is completed
      liveSession.isClosed() shouldBe true
    }
  }

  @Test(timeout = 10000)
  fun testReceive_whileIdle_canBeCancelled() {
    runBlocking {
      val liveSession = createLiveSession(Channel(Channel.UNLIMITED))
      // Dispatchers.Unconfined runs receive() synchronously up to its idle poll suspension point.
      val receiveJob = launch(Dispatchers.Unconfined) { liveSession.receive().collect {} }

      // receive() must suspend while it waits for frames, so that it can be cancelled.
      receiveJob.cancelAndJoin()

      receiveJob.isCancelled shouldBe true
    }
  }

  @Test(timeout = 10000)
  fun testReceive_afterIdle_emitsMessage() {
    runBlocking {
      val incomingChannel = Channel<Frame>(Channel.UNLIMITED)
      val liveSession = createLiveSession(incomingChannel)
      val firstMessage = async(Dispatchers.Unconfined) { liveSession.receive().first() }

      incomingChannel.send(Frame.Text("""{"setupComplete": {}}"""))

      firstMessage.await() shouldBe LiveServerSetupComplete
    }
  }

  @Test(timeout = 10000)
  fun testStopReceiving_whileIdle_completesReceive() {
    runBlocking {
      val liveSession = createLiveSession(Channel(Channel.UNLIMITED))
      val receiveJob = launch(Dispatchers.Unconfined) { liveSession.receive().collect {} }

      liveSession.stopReceiving()

      receiveJob.join()
      receiveJob.isCancelled shouldBe false
    }
  }

  private fun createLiveSession(incomingChannel: Channel<Frame>): LiveSession {
    val mockSession = mockk<DefaultClientWebSocketSession>()
    every { mockSession.coroutineContext } returns EmptyCoroutineContext + Job()
    every { mockSession.incoming } returns incomingChannel
    every { mockSession.closeReason } returns CompletableDeferred()
    return LiveSession(
      session = mockSession,
      blockingDispatcher = Dispatchers.Unconfined,
      firebaseApp = mockk<FirebaseApp>(),
    )
  }

  fun testReceive_voiceActivityMessages() {
    runBlocking {
      val mockSession = mockk<DefaultClientWebSocketSession>()
      val mockFirebaseApp = mockk<FirebaseApp>()
      val incomingChannel = Channel<Frame>(Channel.UNLIMITED)
      val closeReasonDeferred = CompletableDeferred<CloseReason?>()

      val job = Job()
      every { mockSession.coroutineContext } returns EmptyCoroutineContext + job
      every { mockSession.incoming } returns incomingChannel
      every { mockSession.closeReason } returns closeReasonDeferred

      val liveSession =
        LiveSession(
          session = mockSession,
          blockingDispatcher = Dispatchers.Unconfined,
          firebaseApp = mockFirebaseApp,
        )

      incomingChannel.send(
        Frame.Text("""{"voiceActivity": {"type": "ACTIVITY_START", "audioOffset": "2.520s"}}""")
      )
      incomingChannel.send(
        Frame.Text("""{"voiceActivity": {"type": "ACTIVITY_END", "audioOffset": "3.640s"}}""")
      )
      incomingChannel.close()

      val messages = liveSession.receive().toList()
      messages.size shouldBe 2

      val startActivity = messages[0] as LiveServerVoiceActivity
      startActivity.type shouldBe VoiceActivityType.ACTIVITY_START
      startActivity.audioOffset?.inWholeMilliseconds shouldBe 2520

      val endActivity = messages[1] as LiveServerVoiceActivity
      endActivity.type shouldBe VoiceActivityType.ACTIVITY_END
      endActivity.audioOffset?.inWholeMilliseconds shouldBe 3640
    }
  }

  @Test(timeout = 10000)
  fun testSendFunctionResponse_serializesSchedulingAndOmitsWhenNull() {
    runBlocking {
      val mockSession = mockk<DefaultClientWebSocketSession>()
      val sentFrames = mutableListOf<String>()
      every { mockSession.coroutineContext } returns EmptyCoroutineContext + Job()
      every { mockSession.incoming } returns Channel(Channel.UNLIMITED)
      every { mockSession.closeReason } returns CompletableDeferred()
      coEvery { mockSession.send(any()) } coAnswers
        {
          val frame = firstArg<Frame.Text>()
          sentFrames.add(frame.readText())
        }

      val liveSession =
        LiveSession(
          session = mockSession,
          blockingDispatcher = Dispatchers.Unconfined,
          firebaseApp = mockk<FirebaseApp>(),
        )

      val payload = JsonObject(mapOf("forecast" to JsonPrimitive("Sunny")))
      liveSession.sendFunctionResponse(
        listOf(
          FunctionResponsePart(
            name = "get_weather",
            response = payload,
            id = "call_1",
            scheduling = FunctionResponseScheduling.WHEN_IDLE,
          ),
          FunctionResponsePart(
            name = "get_time",
            response = payload,
            id = "call_2",
          ),
        )
      )

      sentFrames.size shouldBe 1
      sentFrames[0].shouldEqualJson(
        """
        {
          "toolResponse": {
            "functionResponses": [
              {
                "name": "get_weather",
                "response": {"forecast": "Sunny"},
                "id": "call_1",
                "parts": [],
                "scheduling": "WHEN_IDLE"
              },
              {
                "name": "get_time",
                "response": {"forecast": "Sunny"},
                "id": "call_2",
                "parts": []
              }
            ]
          }
        }
        """
          .trimIndent()
      )
    }
  }

  @Test(timeout = 10000)
  fun testReceive_interactionStatusMultiTurnSequence() {
    runBlocking {
      val incomingChannel = Channel<Frame>(Channel.UNLIMITED)
      val liveSession = createLiveSession(incomingChannel)

      incomingChannel.send(
        Frame.Text(
          """{"serverContent": {"turnComplete": true, "interactionStatus": "IN_PROGRESS"}}"""
        )
      )
      incomingChannel.send(
        Frame.Text(
          """{"toolCall": {"functionCalls": [{"id": "call_1", "name": "get_weather", "args": {"city": "Seattle"}}]}}"""
        )
      )
      incomingChannel.send(
        Frame.Text("""{"serverContent": {"turnComplete": true, "interactionStatus": "IDLE"}}""")
      )
      incomingChannel.close()

      val messages = liveSession.receive().toList()
      messages.size shouldBe 3

      val intermediate = messages[0].shouldBeInstanceOf<LiveServerContent>()
      intermediate.turnComplete shouldBe true
      intermediate.interactionStatus shouldBe InteractionStatus.IN_PROGRESS

      val toolCall = messages[1].shouldBeInstanceOf<LiveServerToolCall>()
      toolCall.functionCalls.single().name shouldBe "get_weather"

      val finalTurn = messages[2].shouldBeInstanceOf<LiveServerContent>()
      finalTurn.turnComplete shouldBe true
      finalTurn.interactionStatus shouldBe InteractionStatus.IDLE
    }
  }
}
