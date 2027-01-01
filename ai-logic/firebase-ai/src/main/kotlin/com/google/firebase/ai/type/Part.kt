/*
 * Copyright 2023 Google LLC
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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.ByteArrayOutputStream
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonContentPolymorphicSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.json.JSONObject

/** Interface representing data sent to and received from requests. */
public interface Part {
  public val isThought: Boolean
}

/**
 * Represents text or string based data sent to and received from requests.
 *
 * @property text The text content of the part.
 * @property isThought Indicates whether the response is a thought.
 * @property thoughtSignature Optional A blob used to by the model to preserve state.
 * @property speechMetadata Optional [SpeechMetadata] used to guide speech generation for this text,
 *   such as the speaker and vocal style.
 */
@OptIn(PublicPreviewAPI::class)
public class TextPart
internal constructor(
  public val text: String,
  public override val isThought: Boolean,
  public val thoughtSignature: String?,
  @PublicPreviewAPI public val speechMetadata: SpeechMetadata? = null,
) : Part {

  public constructor(text: String) : this(text, false, null)

  /**
   * @param text The text content of the part.
   * @param speechMetadata The [SpeechMetadata] used to guide speech generation for this text.
   */
  public constructor(
    text: String,
    speechMetadata: SpeechMetadata,
  ) : this(text, false, null, speechMetadata)

  public companion object {
    /**
     * Creates a [TextPart] with advanced thinking metadata.
     *
     * @param text The text content of the part.
     * @param isThought Indicates whether the response is a thought.
     * @param thoughtSignature The signature associated with the thought, if any.
     */
    @JvmStatic
    @PublicPreviewAPI
    public fun createWithThinking(
      text: String,
      isThought: Boolean,
      thoughtSignature: String?,
    ): TextPart = TextPart(text, isThought, thoughtSignature)
  }

  @Serializable
  internal data class Internal(
    val text: String,
    val thought: Boolean? = null,
    val thoughtSignature: String? = null,
    val speechMetadata: SpeechMetadataInternal? = null,
  ) : InternalPart
}

/**
 * Represents the code execution result from the model.
 *
 * @property outcome The result of the execution.
 * @property output The stdout from the code execution, or an error message if it failed.
 * @property isThought Indicates whether the response is a thought.
 */
public class CodeExecutionResultPart
internal constructor(
  public val outcome: String,
  public val output: String,
  public override val isThought: Boolean,
  public val thoughtSignature: String?,
) : Part {

  /** Indicates if the code execution was successful */
  public fun executionSucceeded(): Boolean = (outcome.lowercase() == "outcome_ok")

  public companion object {
    /**
     * Creates a [CodeExecutionResultPart] with advanced thinking metadata.
     *
     * @param outcome The result of the execution.
     * @param output The stdout from the code execution, or an error message if it failed.
     * @param isThought Indicates whether the response is a thought.
     * @param thoughtSignature The signature associated with the thought, if any.
     */
    @JvmStatic
    @PublicPreviewAPI
    public fun createWithThinking(
      outcome: String,
      output: String,
      isThought: Boolean,
      thoughtSignature: String?,
    ): CodeExecutionResultPart =
      CodeExecutionResultPart(outcome, output, isThought, thoughtSignature)
  }

  @Serializable
  internal data class Internal(
    val codeExecutionResult: CodeExecutionResult,
    val thought: Boolean? = null,
    val thoughtSignature: String? = null,
  ) : InternalPart {

    @Serializable internal data class CodeExecutionResult(val outcome: String, val output: String)
  }
}

/**
 * Represents the code that was executed by the model.
 *
 * @property language The programming language of the code.
 * @property code The source code to be executed.
 * @property isThought Indicates whether the response is a thought.
 */
public class ExecutableCodePart
internal constructor(
  public val language: String,
  public val code: String,
  public override val isThought: Boolean,
  public val thoughtSignature: String?,
) : Part {

  public companion object {
    /**
     * Creates an [ExecutableCodePart] with advanced thinking metadata.
     *
     * @param language The programming language of the code.
     * @param code The source code to be executed.
     * @param isThought Indicates whether the response is a thought.
     * @param thoughtSignature The signature associated with the thought, if any.
     */
    @JvmStatic
    @PublicPreviewAPI
    public fun createWithThinking(
      language: String,
      code: String,
      isThought: Boolean,
      thoughtSignature: String?,
    ): ExecutableCodePart = ExecutableCodePart(language, code, isThought, thoughtSignature)
  }

  @Serializable
  internal data class Internal(
    val executableCode: ExecutableCode,
    val thought: Boolean? = null,
    val thoughtSignature: String? = null,
  ) : InternalPart {

    @Serializable internal data class ExecutableCode(val language: String, val code: String)
  }
}

/**
 * Represents image data sent to and received from requests. The image is converted client-side to
 * JPEG encoding at 80% quality before being sent to the server.
 */
public class ImagePart
internal constructor(
  public val image: Bitmap,
  public val displayName: String?,
  public override val isThought: Boolean,
  public val thoughtSignature: String?,
) : Part {

  /** @param image [Bitmap] to convert into a [Part] */
  public constructor(image: Bitmap) : this(image, null, false, null)

  /** @param image [Bitmap] to convert into a [Part] */
  public constructor(image: Bitmap, displayName: String) : this(image, displayName, false, null)

  public companion object {
    /**
     * Creates an [ImagePart] with advanced thinking metadata.
     *
     * @param image [Bitmap] to convert into a [Part].
     * @param displayName The name of the file, including the extension.
     * @param isThought Indicates whether the response is a thought.
     * @param thoughtSignature The signature associated with the thought, if any.
     */
    @JvmStatic
    @PublicPreviewAPI
    public fun createWithThinking(
      image: Bitmap,
      displayName: String?,
      isThought: Boolean,
      thoughtSignature: String?,
    ): ImagePart = ImagePart(image, displayName, isThought, thoughtSignature)
  }

  internal fun toInlineDataPart() =
    InlineDataPart(
      android.util.Base64.decode(encodeBitmapToBase64Jpeg(image), BASE_64_FLAGS),
      "image/jpeg",
      displayName,
      isThought,
      thoughtSignature,
    )
}

/** Represents binary data with an associated MIME type sent to and received from requests. */
public class InlineDataPart
internal constructor(
  public val inlineData: ByteArray,
  public val mimeType: String,
  public val displayName: String?,
  public override val isThought: Boolean,
  public val thoughtSignature: String?,
) : Part {

  /**
   * @param inlineData the binary data as a [ByteArray]
   * @param mimeType an IANA standard MIME type. For supported values, see the
   *   [Firebase documentation](https://firebase.google.com/docs/ai-logic/input-file-requirements).
   */
  public constructor(
    inlineData: ByteArray,
    mimeType: String,
  ) : this(inlineData, mimeType, null, false, null)

  /**
   * @param inlineData the binary data as a [ByteArray]
   * @param mimeType an IANA standard MIME type. For supported values, see the
   *   [Firebase documentation](https://firebase.google.com/docs/ai-logic/input-file-requirements).
   * @param displayName the name of the file, including the extension
   */
  public constructor(
    inlineData: ByteArray,
    mimeType: String,
    displayName: String,
  ) : this(inlineData, mimeType, displayName, false, null)

  public companion object {
    /**
     * Creates an [InlineDataPart] with advanced thinking metadata.
     *
     * @param inlineData The binary data as a [ByteArray].
     * @param mimeType An IANA standard MIME type.
     * @param displayName The name of the file, including the extension.
     * @param isThought Indicates whether the response is a thought.
     * @param thoughtSignature The signature associated with the thought, if any.
     */
    @JvmStatic
    @PublicPreviewAPI
    public fun createWithThinking(
      inlineData: ByteArray,
      mimeType: String,
      displayName: String?,
      isThought: Boolean,
      thoughtSignature: String?,
    ): InlineDataPart =
      InlineDataPart(inlineData, mimeType, displayName, isThought, thoughtSignature)
  }

  @Serializable
  internal data class Internal(
    val inlineData: InlineData.Internal,
    val thought: Boolean? = null,
    val thoughtSignature: String? = null,
  ) : InternalPart
}

/**
 * Represents binary data with an associated MIME type.
 *
 * @property data the binary data as a [ByteArray]
 * @property mimeType an IANA standard MIME type.
 * @property displayName the file name
 */
public class InlineData(
  public val data: ByteArray,
  public val mimeType: String,
  public val displayName: String?,
) {

  public constructor(data: ByteArray, mimeType: String) : this(data, mimeType, null)

  @Serializable
  internal data class Internal(val mimeType: String, val data: Base64, val displayName: String?)

  internal fun toInternal() =
    Internal(mimeType, android.util.Base64.encodeToString(data, BASE_64_FLAGS), displayName)
}

/** Represents function call name and params received from requests. */
public class FunctionCallPart
internal constructor(
  public val name: String,
  public val args: Map<String, JsonElement>,
  public val id: String? = null,
  public override val isThought: Boolean,
  public val thoughtSignature: String?,
) : Part {

  /**
   * @param name the name of the function to call
   * @param args the function parameters and values as a [Map]
   * @param id Unique id of the function call. If present, the returned [FunctionResponsePart]
   *   should have a matching `id` field.
   */
  @JvmOverloads
  public constructor(
    name: String,
    args: Map<String, JsonElement>,
    id: String? = null,
  ) : this(name, args, id, false, null)

  public companion object {
    /**
     * Creates a [FunctionCallPart] with advanced thinking metadata.
     *
     * @param name The name of the function to call.
     * @param args The function parameters and values as a [Map].
     * @param id Unique id of the function call.
     * @param isThought Indicates whether the response is a thought.
     * @param thoughtSignature The signature associated with the thought, if any.
     */
    @JvmStatic
    @PublicPreviewAPI
    public fun createWithThinking(
      name: String,
      args: Map<String, JsonElement>,
      id: String?,
      isThought: Boolean,
      thoughtSignature: String?,
    ): FunctionCallPart = FunctionCallPart(name, args, id, isThought, thoughtSignature)
  }

  @Serializable
  internal data class Internal(
    val functionCall: FunctionCall,
    val thought: Boolean? = null,
    val thoughtSignature: String? = null,
  ) : InternalPart {

    @Serializable
    internal data class FunctionCall(
      val name: String,
      val args: Map<String, JsonElement?>? = null,
      val id: String? = null,
    )
  }
}

/** Represents function call output to be returned to the model when it requests a function call. */
@OptIn(PublicPreviewAPI::class)
public class FunctionResponsePart
internal constructor(
  public val name: String,
  public val response: JsonObject,
  public val id: String? = null,
  public val parts: List<Part> = emptyList(),
  public override val isThought: Boolean,
  public val thoughtSignature: String?,
  @PublicPreviewAPI public val scheduling: FunctionResponseScheduling? = null,
) : Part {

  /**
   * @param name The name of the called function.
   * @param response The response produced by the function as a [JSONObject].
   * @param id Matching `id` for a [FunctionCallPart], if one was provided.
   * @param parts Additional response parts, if any.
   */
  @JvmOverloads
  public constructor(
    name: String,
    response: JsonObject,
    id: String? = null,
    parts: List<Part> = emptyList(),
  ) : this(name, response, id, parts, false, null, null)

  /**
   * @param name The name of the called function.
   * @param response The response produced by the function as a [JsonObject].
   * @param id Matching `id` for a [FunctionCallPart], if one was provided.
   * @param parts Additional response parts, if any.
   * @param scheduling Optional scheduling policy for responses to
   *   [LiveFunctionBehavior.NON_BLOCKING] function calls in a Live API session. When `null`,
   *   omitted from the request so the server uses the model's default behavior. Not supported by
   *   all models.
   */
  public constructor(
    name: String,
    response: JsonObject,
    id: String? = null,
    parts: List<Part> = emptyList(),
    scheduling: FunctionResponseScheduling?,
  ) : this(name, response, id, parts, false, null, scheduling)

  @Serializable
  internal data class Internal(
    val functionResponse: FunctionResponse,
    val thought: Boolean? = null,
    val thoughtSignature: String? = null,
  ) : InternalPart {

    @Serializable
    internal data class FunctionResponse(
      val name: String,
      val response: JsonObject,
      val id: String? = null,
      val parts: List<InternalPart>? = null,
      val scheduling: FunctionResponseScheduling.Internal? = null,
    )
  }

  internal fun toInternalFunctionResponse(): Internal.FunctionResponse {
    return Internal.FunctionResponse(
      name,
      response,
      id,
      parts.map { it.toInternal(true) },
      scheduling?.toInternal(),
    )
  }

  internal fun normalizeAgainstCall(call: FunctionCallPart): FunctionResponsePart {
    return FunctionResponsePart(call.name, this.response, call.id, this.parts, this.scheduling)
  }

  public companion object {
    public fun from(jsonObject: JsonObject, parts: List<Part> = emptyList()): FunctionResponsePart {
      return FunctionResponsePart("", jsonObject, null, parts)
    }

    /**
     * Creates a [FunctionResponsePart] with advanced thinking metadata.
     *
     * @param name The name of the called function.
     * @param response The response produced by the function as a [JsonObject].
     * @param id Matching `id` for a [FunctionCallPart], if one was provided.
     * @param parts Additional response parts, if any.
     * @param isThought Indicates whether the response is a thought.
     * @param thoughtSignature The signature associated with the thought, if any.
     */
    @JvmStatic
    @PublicPreviewAPI
    public fun createWithThinking(
      name: String,
      response: JsonObject,
      id: String?,
      parts: List<Part>,
      isThought: Boolean,
      thoughtSignature: String?,
    ): FunctionResponsePart =
      FunctionResponsePart(name, response, id, parts, isThought, thoughtSignature)
  }
}

/** Represents file data stored in Cloud Storage for Firebase, referenced by URI. */
public class FileDataPart
internal constructor(
  public val uri: String,
  public val mimeType: String,
  public override val isThought: Boolean,
  public val thoughtSignature: String?,
) : Part {

  /**
   * @param uri The `"gs://"`-prefixed URI of the file in Cloud Storage for Firebase, for example,
   *   `"gs://bucket-name/path/image.jpg"`
   * @param mimeType an IANA standard MIME type. For supported MIME type values see the
   *   [Firebase documentation](https://firebase.google.com/docs/ai-logic/input-file-requirements).
   */
  public constructor(uri: String, mimeType: String) : this(uri, mimeType, false, null)

  public companion object {
    /**
     * Creates a [FileDataPart] with advanced thinking metadata.
     *
     * @param uri The `"gs://"`-prefixed URI of the file in Cloud Storage for Firebase.
     * @param mimeType An IANA standard MIME type.
     * @param isThought Indicates whether the response is a thought.
     * @param thoughtSignature The signature associated with the thought, if any.
     */
    @JvmStatic
    @PublicPreviewAPI
    public fun createWithThinking(
      uri: String,
      mimeType: String,
      isThought: Boolean,
      thoughtSignature: String?,
    ): FileDataPart = FileDataPart(uri, mimeType, isThought, thoughtSignature)
  }

  @Serializable
  internal data class Internal(
    val fileData: FileData,
    val thought: Boolean? = null,
    val thoughtSignature: String? = null,
  ) : InternalPart {

    @Serializable internal data class FileData(val mimeType: String, val fileUri: String)
  }
}

internal data class UnknownPart(
  public override val isThought: Boolean = false,
  public val thoughtSignature: String? = null,
) : Part {
  @Serializable
  internal data class Internal(val thought: Boolean? = null, val thoughtSignature: String? = null) :
    InternalPart
}

/** Returns the part as a [String] if it represents text, and null otherwise */
public fun Part.asTextOrNull(): String? = (this as? TextPart)?.text

/** Returns the part as a [Bitmap] if it represents an image, and null otherwise */
public fun Part.asImageOrNull(): Bitmap? = (this as? ImagePart)?.image

/** Returns the part as a [InlineDataPart] if it represents inline data, and null otherwise */
public fun Part.asInlineDataPartOrNull(): InlineDataPart? = this as? InlineDataPart

/** Returns the part as a [FileDataPart] if it represents a file, and null otherwise */
public fun Part.asFileDataOrNull(): FileDataPart? = this as? FileDataPart

internal typealias Base64 = String

internal const val BASE_64_FLAGS = android.util.Base64.NO_WRAP

@Serializable(PartSerializer::class) internal sealed interface InternalPart

internal object PartSerializer :
  JsonContentPolymorphicSerializer<InternalPart>(InternalPart::class) {

  private val TAG = PartSerializer::javaClass.name

  override fun selectDeserializer(element: JsonElement): DeserializationStrategy<InternalPart> {
    val jsonObject = element.jsonObject
    return when {
      "text" in jsonObject -> TextPart.Internal.serializer()
      "executableCode" in jsonObject -> ExecutableCodePart.Internal.serializer()
      "codeExecutionResult" in jsonObject -> CodeExecutionResultPart.Internal.serializer()
      "functionCall" in jsonObject -> FunctionCallPart.Internal.serializer()
      "functionResponse" in jsonObject -> FunctionResponsePart.Internal.serializer()
      "inlineData" in jsonObject -> InlineDataPart.Internal.serializer()
      "fileData" in jsonObject -> FileDataPart.Internal.serializer()
      else -> {
        Log.w(TAG, "Unknown part type received, ignoring.")
        UnknownPart.Internal.serializer()
      }
    }
  }
}

@OptIn(PublicPreviewAPI::class)
internal fun Part.toInternal(ignoreThoughtFlag: Boolean = false): InternalPart {
  val thought = if (ignoreThoughtFlag) null else isThought
  return when (this) {
    is TextPart -> TextPart.Internal(text, thought, thoughtSignature, speechMetadata?.toInternal())
    is ImagePart ->
      InlineDataPart.Internal(
        InlineData.Internal("image/jpeg", encodeBitmapToBase64Jpeg(image), displayName),
        thought,
        thoughtSignature,
      )
    is InlineDataPart ->
      InlineDataPart.Internal(
        InlineData.Internal(
          mimeType,
          android.util.Base64.encodeToString(inlineData, BASE_64_FLAGS),
          displayName,
        ),
        thought,
        thoughtSignature,
      )
    is FunctionCallPart ->
      FunctionCallPart.Internal(
        FunctionCallPart.Internal.FunctionCall(name, args, id),
        thought,
        thoughtSignature,
      )
    is FunctionResponsePart ->
      FunctionResponsePart.Internal(
        FunctionResponsePart.Internal.FunctionResponse(
          name,
          response,
          id,
          if (parts.isEmpty()) null else parts.map { it.toInternal(true) },
          scheduling?.toInternal(),
        ),
        thought,
        thoughtSignature,
      )
    is FileDataPart ->
      FileDataPart.Internal(
        FileDataPart.Internal.FileData(mimeType = mimeType, fileUri = uri),
        thought,
        thoughtSignature,
      )
    is ExecutableCodePart ->
      ExecutableCodePart.Internal(
        ExecutableCodePart.Internal.ExecutableCode(language, code),
        thought,
        thoughtSignature,
      )
    is CodeExecutionResultPart ->
      CodeExecutionResultPart.Internal(
        CodeExecutionResultPart.Internal.CodeExecutionResult(outcome, output),
        thought,
        thoughtSignature,
      )
    else ->
      throw com.google.firebase.ai.type.SerializationException(
        "The given subclass of Part (${javaClass.simpleName}) is not supported in the serialization yet."
      )
  }
}

private fun encodeBitmapToBase64Jpeg(input: Bitmap): String {
  ByteArrayOutputStream().let {
    input.compress(Bitmap.CompressFormat.JPEG, 80, it)
    return android.util.Base64.encodeToString(it.toByteArray(), BASE_64_FLAGS)
  }
}

@OptIn(PublicPreviewAPI::class)
internal fun InternalPart.toPublic(): Part {
  return when (this) {
    is TextPart.Internal ->
      TextPart(text, thought ?: false, thoughtSignature, speechMetadata?.toPublic())
    is InlineDataPart.Internal -> {
      val data = android.util.Base64.decode(inlineData.data, BASE_64_FLAGS)
      if (inlineData.mimeType.contains("image")) {
        ImagePart(
          decodeBitmapFromImage(data),
          inlineData.displayName,
          thought ?: false,
          thoughtSignature,
        )
      } else {
        InlineDataPart(
          data,
          inlineData.mimeType,
          inlineData.displayName,
          thought ?: false,
          thoughtSignature,
        )
      }
    }
    is FunctionCallPart.Internal ->
      FunctionCallPart(
        functionCall.name,
        functionCall.args.orEmpty().mapValues { it.value ?: JsonNull },
        functionCall.id,
        thought ?: false,
        thoughtSignature,
      )
    is FunctionResponsePart.Internal ->
      FunctionResponsePart(
        functionResponse.name,
        functionResponse.response,
        functionResponse.id,
        functionResponse.parts?.map { it.toPublic() } ?: emptyList(),
        thought ?: false,
        thoughtSignature,
        functionResponse.scheduling?.toPublic(),
      )
    is FileDataPart.Internal ->
      FileDataPart(fileData.fileUri, fileData.mimeType, thought ?: false, thoughtSignature)
    is ExecutableCodePart.Internal ->
      ExecutableCodePart(
        executableCode.language,
        executableCode.code,
        thought ?: false,
        thoughtSignature,
      )
    is CodeExecutionResultPart.Internal ->
      CodeExecutionResultPart(
        codeExecutionResult.outcome,
        codeExecutionResult.output,
        thought ?: false,
        thoughtSignature,
      )
    is UnknownPart.Internal -> UnknownPart(thought ?: false, thoughtSignature)
    else ->
      throw com.google.firebase.ai.type.SerializationException(
        "Unsupported part type \"${javaClass.simpleName}\" provided. This model may not be supported by this SDK."
      )
  }
}

private fun decodeBitmapFromImage(input: ByteArray) =
  BitmapFactory.decodeByteArray(input, 0, input.size)
