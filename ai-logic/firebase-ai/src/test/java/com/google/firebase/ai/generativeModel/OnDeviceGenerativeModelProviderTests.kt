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

package com.google.firebase.ai.generativemodel

import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.InferenceSource
import com.google.firebase.ai.OnDeviceConfig
import com.google.firebase.ai.OnDeviceModelOption
import com.google.firebase.ai.ondevice.interop.Candidate as OnDeviceCandidate
import com.google.firebase.ai.ondevice.interop.Content as OnDeviceContent
import com.google.firebase.ai.ondevice.interop.CountTokensResponse as OnDeviceCountTokensResponse
import com.google.firebase.ai.ondevice.interop.FinishReason as OnDeviceFinishReason
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceInvalidRequestException
import com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceNotAvailableException
import com.google.firebase.ai.ondevice.interop.FunctionCallPart as OnDeviceFunctionCallPart
import com.google.firebase.ai.ondevice.interop.FunctionResponsePart as OnDeviceFunctionResponsePart
import com.google.firebase.ai.ondevice.interop.GenerateContentResponse as OnDeviceGenerateContentResponse
import com.google.firebase.ai.ondevice.interop.GenerativeModel as OnDeviceGenerativeModel
import com.google.firebase.ai.toInterop
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FirebaseAIException
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.JsonSchema
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.Tool
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Before
import org.junit.Test

@OptIn(PublicPreviewAPI::class)
internal class OnDeviceGenerativeModelProviderTests {
  private lateinit var onDeviceModel: OnDeviceGenerativeModel
  private lateinit var onDeviceConfig: OnDeviceConfig
  private lateinit var provider: OnDeviceGenerativeModelProvider
  private val prompt = listOf(Content(parts = listOf(TextPart("test prompt"))))

  @Before
  fun setup() {
    onDeviceModel = mockk<OnDeviceGenerativeModel>()
    onDeviceConfig =
      OnDeviceConfig(mode = InferenceMode.ONLY_ON_DEVICE, temperature = 0.5f, topK = 40, seed = 123)
    provider = OnDeviceGenerativeModelProvider(onDeviceModel, onDeviceConfig)
  }

  @Test
  fun `generateContent throws when model is not available`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns false

    val exception = shouldThrow<FirebaseAIException> { provider.generateContent(prompt) }
    exception.cause!!::class shouldBe FirebaseAIOnDeviceNotAvailableException::class
  }

  @Test
  fun `generateContent returns response when successful`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val onDeviceResponse =
      OnDeviceGenerateContentResponse(
        listOf(OnDeviceCandidate("generated text", OnDeviceFinishReason.STOP))
      )
    coEvery { onDeviceModel.generateContent(any()) } returns onDeviceResponse

    val response = provider.generateContent(prompt)

    response.text shouldBe "generated text"
    response.candidates.first().content.role shouldBe "model"
    response.inferenceSource shouldBe InferenceSource.ON_DEVICE
  }

  @Test
  fun `countTokens returns count when successful`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val onDeviceResponse = OnDeviceCountTokensResponse(42)
    coEvery { onDeviceModel.countTokens(any()) } returns onDeviceResponse

    val response = provider.countTokens(prompt)

    response.totalTokens shouldBe 42
  }

  @Test
  fun `generateContentStream returns flow when successful`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val onDeviceResponse =
      OnDeviceGenerateContentResponse(
        listOf(OnDeviceCandidate("streamed text", OnDeviceFinishReason.STOP))
      )
    every { onDeviceModel.generateContentStream(any()) } returns flowOf(onDeviceResponse)

    val response = provider.generateContentStream(prompt).first()

    response.text shouldBe "streamed text"
    response.candidates.first().content.role shouldBe "model"
    response.inferenceSource shouldBe InferenceSource.ON_DEVICE
  }

  private data class TestMovieReview(val title: String, val rating: Int)

  @Test
  fun `generateObject delegates to onDeviceModel`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val dummyInstance = TestMovieReview("Inception", 5)
    val schema: JsonSchema<TestMovieReview> = mockk {
      every { clazz } returns TestMovieReview::class
    }
    val interopResponse =
      com.google.firebase.ai.ondevice.interop.GenerateObjectResponse<TestMovieReview>(
        instance = dummyInstance
      )
    coEvery {
      onDeviceModel.generateObject(any(), any<kotlin.reflect.KClass<TestMovieReview>>())
    } returns interopResponse

    val response = provider.generateObject(schema, prompt)

    response.response.inferenceSource shouldBe InferenceSource.ON_DEVICE
    response.response.candidates.first().content.role shouldBe "model"
    response.getObject() shouldBe dummyInstance
  }

  @Test
  fun `generateContent throws when prompt is empty`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true

    val exception =
      shouldThrow<com.google.firebase.ai.type.FirebaseAIOnDeviceInvalidRequestException> {
        provider.generateContent(emptyList())
      }
    exception.cause!!::class shouldBe FirebaseAIOnDeviceInvalidRequestException::class
  }

  @Test
  fun `generateContent throws when prompt has no parts`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val promptNoParts = listOf(Content(parts = emptyList()))

    val exception =
      shouldThrow<com.google.firebase.ai.type.FirebaseAIOnDeviceInvalidRequestException> {
        provider.generateContent(promptNoParts)
      }
    exception.cause!!::class shouldBe FirebaseAIOnDeviceInvalidRequestException::class
  }

  @Test
  fun `generateContent throws when prompt has unsupported part`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val unknownPart =
      object : com.google.firebase.ai.type.Part {
        override val isThought: Boolean = false
      }
    val promptWithUnknownPart = listOf(Content(parts = listOf(TextPart("hello"), unknownPart)))

    val exception =
      shouldThrow<com.google.firebase.ai.type.FirebaseAIOnDeviceInvalidRequestException> {
        provider.generateContent(promptWithUnknownPart)
      }
    exception.cause!!::class shouldBe FirebaseAIOnDeviceInvalidRequestException::class
  }

  @Test
  fun `generateContent passes multiple text and image parts in order`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
    coEvery { onDeviceModel.generateContent(capture(capturedRequest)) } returns
      OnDeviceGenerateContentResponse(
        listOf(OnDeviceCandidate("response text", OnDeviceFinishReason.STOP))
      )
    val bitmap1 = mockk<android.graphics.Bitmap>()
    val bitmap2 = mockk<android.graphics.Bitmap>()
    val image1 = com.google.firebase.ai.type.ImagePart(bitmap1)
    val image2 = com.google.firebase.ai.type.ImagePart(bitmap2)
    val promptWithMultipleParts =
      listOf(Content(parts = listOf(TextPart("hello"), image1, TextPart("world"), image2)))

    provider.generateContent(promptWithMultipleParts)

    val contents = capturedRequest.captured.contents
    contents shouldHaveSize 1
    contents[0].role shouldBe OnDeviceContent.Role.USER
    val parts = contents[0].parts
    parts.size shouldBe 4
    (parts[0] as com.google.firebase.ai.ondevice.interop.TextPart).text shouldBe "hello"
    (parts[1] as com.google.firebase.ai.ondevice.interop.ImagePart).bitmap shouldBe bitmap1
    (parts[2] as com.google.firebase.ai.ondevice.interop.TextPart).text shouldBe "world"
    (parts[3] as com.google.firebase.ai.ondevice.interop.ImagePart).bitmap shouldBe bitmap2
  }

  @Test
  fun `OnDeviceConfig can be constructed with OnDeviceModelOption`() {
    val config =
      OnDeviceConfig(
        mode = InferenceMode.ONLY_ON_DEVICE,
        modelOption = OnDeviceModelOption.PREVIEW_FAST,
      )
    config.modelOption shouldBe OnDeviceModelOption.PREVIEW_FAST
  }

  @Test
  fun `OnDeviceModelOption toInterop maps correctly`() {
    val option = OnDeviceModelOption.PREVIEW_FAST

    val interopConfig = option.toInterop()

    interopConfig.modelConfig?.releaseStage shouldBe
      com.google.firebase.ai.ondevice.interop.ModelReleaseStage.PREVIEW
    interopConfig.modelConfig?.preference shouldBe
      com.google.firebase.ai.ondevice.interop.ModelPreference.FAST
  }

  @Test
  fun `generateContent preserves roles and turns for multi-turn prompts`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
    coEvery { onDeviceModel.generateContent(capture(capturedRequest)) } returns
      OnDeviceGenerateContentResponse(
        listOf(OnDeviceCandidate("response text", OnDeviceFinishReason.STOP))
      )

    val multiPrompt =
      listOf(
        Content(role = "user", parts = listOf(TextPart("hello"))),
        Content(role = "model", parts = listOf(TextPart("hi there"))),
        Content(role = "user", parts = listOf(TextPart("how are you?"))),
      )

    provider.generateContent(multiPrompt)

    val contents = capturedRequest.captured.contents
    contents shouldHaveSize 3
    contents[0].role shouldBe OnDeviceContent.Role.USER
    contents[0].parts.map { (it as com.google.firebase.ai.ondevice.interop.TextPart).text } shouldBe
      listOf("hello")
    contents[1].role shouldBe OnDeviceContent.Role.MODEL
    contents[1].parts.map { (it as com.google.firebase.ai.ondevice.interop.TextPart).text } shouldBe
      listOf("hi there")
    contents[2].role shouldBe OnDeviceContent.Role.USER
    contents[2].parts.map { (it as com.google.firebase.ai.ondevice.interop.TextPart).text } shouldBe
      listOf("how are you?")
  }

  @Test
  fun `generateContent defaults null role to USER`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
    coEvery { onDeviceModel.generateContent(capture(capturedRequest)) } returns
      OnDeviceGenerateContentResponse(
        listOf(OnDeviceCandidate("response text", OnDeviceFinishReason.STOP))
      )

    val promptWithNullRole = listOf(Content(role = null, parts = listOf(TextPart("hello"))))

    provider.generateContent(promptWithNullRole)

    val contents = capturedRequest.captured.contents
    contents shouldHaveSize 1
    contents[0].role shouldBe OnDeviceContent.Role.USER
    (contents[0].parts.single() as com.google.firebase.ai.ondevice.interop.TextPart).text shouldBe
      "hello"
  }

  @Test
  fun `generateContent maps deprecated function role to USER`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
    coEvery { onDeviceModel.generateContent(capture(capturedRequest)) } returns
      OnDeviceGenerateContentResponse(
        listOf(OnDeviceCandidate("response text", OnDeviceFinishReason.STOP))
      )

    val promptWithFunctionRole =
      listOf(
        Content(
          role = "function",
          parts =
            listOf(
              FunctionResponsePart(
                name = "fetchWeather",
                response = buildJsonObject { put("condition", "sunny") },
                id = "call-1",
              )
            ),
        )
      )

    provider.generateContent(promptWithFunctionRole)

    val contents = capturedRequest.captured.contents
    contents shouldHaveSize 1
    contents[0].role shouldBe OnDeviceContent.Role.USER
    val responsePart = contents[0].parts.single() as OnDeviceFunctionResponsePart
    responsePart.name shouldBe "fetchWeather"
    responsePart.response shouldBe mapOf("condition" to "sunny")
    responsePart.id shouldBe "call-1"
  }

  @Test
  fun `generateContent throws when prompt has unsupported role`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val promptWithUnsupportedRole =
      listOf(Content(role = "system", parts = listOf(TextPart("hello"))))

    val exception =
      shouldThrow<com.google.firebase.ai.type.FirebaseAIOnDeviceInvalidRequestException> {
        provider.generateContent(promptWithUnsupportedRole)
      }
    exception.cause!!::class shouldBe FirebaseAIOnDeviceInvalidRequestException::class
  }

  @Test
  fun `generateContent throws when any content turn in multi-turn prompt has no parts`(): Unit =
    runBlocking {
      coEvery { onDeviceModel.isAvailable() } returns true
      val multiTurnWithEmpty =
        listOf(
          Content(role = "user", parts = listOf(TextPart("hello"))),
          Content(role = "model", parts = emptyList()),
        )

      val exception =
        shouldThrow<com.google.firebase.ai.type.FirebaseAIOnDeviceInvalidRequestException> {
          provider.generateContent(multiTurnWithEmpty)
        }
      exception.cause!!::class shouldBe FirebaseAIOnDeviceInvalidRequestException::class
    }

  @Test
  fun `countTokens preserves multi-turn contents and roles`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
    coEvery { onDeviceModel.countTokens(capture(capturedRequest)) } returns
      OnDeviceCountTokensResponse(15)

    val multiPrompt =
      listOf(
        Content(role = "user", parts = listOf(TextPart("hello"))),
        Content(role = "model", parts = listOf(TextPart("hi"))),
      )

    val response = provider.countTokens(multiPrompt)

    response.totalTokens shouldBe 15
    capturedRequest.captured.contents shouldHaveSize 2
    capturedRequest.captured.contents[0].role shouldBe OnDeviceContent.Role.USER
    capturedRequest.captured.contents[1].role shouldBe OnDeviceContent.Role.MODEL
  }

  @Test
  fun `generateContentStream preserves multi-turn contents and roles`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
    every { onDeviceModel.generateContentStream(capture(capturedRequest)) } returns
      flowOf(
        OnDeviceGenerateContentResponse(
          listOf(OnDeviceCandidate("streamed text", OnDeviceFinishReason.STOP))
        )
      )

    val multiPrompt =
      listOf(
        Content(role = "user", parts = listOf(TextPart("hello"))),
        Content(role = "model", parts = listOf(TextPart("hi"))),
        Content(role = "user", parts = listOf(TextPart("next"))),
      )

    provider.generateContentStream(multiPrompt).first()

    capturedRequest.captured.contents shouldHaveSize 3
    capturedRequest.captured.contents.map { it.role } shouldBe
      listOf(OnDeviceContent.Role.USER, OnDeviceContent.Role.MODEL, OnDeviceContent.Role.USER)
  }

  @Test
  fun `generateObject preserves multi-turn contents and roles`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
    val dummyInstance = TestMovieReview("Inception", 5)
    val schema: JsonSchema<TestMovieReview> = mockk {
      every { clazz } returns TestMovieReview::class
    }
    coEvery {
      onDeviceModel.generateObject(
        capture(capturedRequest),
        any<kotlin.reflect.KClass<TestMovieReview>>(),
      )
    } returns
      com.google.firebase.ai.ondevice.interop.GenerateObjectResponse(instance = dummyInstance)

    val multiPrompt =
      listOf(
        Content(role = "user", parts = listOf(TextPart("Review Inception"))),
        Content(role = "model", parts = listOf(TextPart("Great movie"))),
        Content(role = "user", parts = listOf(TextPart("Return JSON"))),
      )

    provider.generateObject(schema, multiPrompt)

    capturedRequest.captured.contents shouldHaveSize 3
    capturedRequest.captured.contents.map { it.role } shouldBe
      listOf(OnDeviceContent.Role.USER, OnDeviceContent.Role.MODEL, OnDeviceContent.Role.USER)
  }

  @Test
  fun `generateContent includes systemInstruction when configured`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
    coEvery { onDeviceModel.generateContent(capture(capturedRequest)) } returns
      OnDeviceGenerateContentResponse(
        listOf(OnDeviceCandidate("response text", OnDeviceFinishReason.STOP))
      )

    val providerWithSystemInstruction =
      OnDeviceGenerativeModelProvider(
        onDeviceModel,
        onDeviceConfig,
        Content(parts = listOf(TextPart("You are a helpful assistant."))),
      )

    providerWithSystemInstruction.generateContent(prompt)

    capturedRequest.captured.systemInstruction?.text shouldBe "You are a helpful assistant."
  }

  @Test
  fun `generateContent concatenates multiple text parts in systemInstruction`(): Unit =
    runBlocking {
      coEvery { onDeviceModel.isAvailable() } returns true
      val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
      coEvery { onDeviceModel.generateContent(capture(capturedRequest)) } returns
        OnDeviceGenerateContentResponse(
          listOf(OnDeviceCandidate("response text", OnDeviceFinishReason.STOP))
        )

      val providerWithSystemInstruction =
        OnDeviceGenerativeModelProvider(
          onDeviceModel,
          onDeviceConfig,
          Content(parts = listOf(TextPart("Be concise."), TextPart("Respond in piratical tone."))),
        )

      providerWithSystemInstruction.generateContent(prompt)

      capturedRequest.captured.systemInstruction?.text shouldBe
        "Be concise.\nRespond in piratical tone."
    }

  @Test
  fun `generateContent throws when systemInstruction has non-text part`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    val image = com.google.firebase.ai.type.ImagePart(mockk<android.graphics.Bitmap>())
    val providerWithInvalidSystemInstruction =
      OnDeviceGenerativeModelProvider(
        onDeviceModel,
        onDeviceConfig,
        Content(parts = listOf(TextPart("system instruction"), image)),
      )

    val exception =
      shouldThrow<com.google.firebase.ai.type.FirebaseAIOnDeviceInvalidRequestException> {
        providerWithInvalidSystemInstruction.generateContent(prompt)
      }
    exception.cause!!::class shouldBe FirebaseAIOnDeviceInvalidRequestException::class
  }

  @Test
  fun `generateContent includes enableThinking and maps thoughtProcess to thoughtSummary`(): Unit =
    runBlocking {
      coEvery { onDeviceModel.isAvailable() } returns true
      coEvery { onDeviceModel.isThinkingModeAvailable() } returns true
      val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
      coEvery { onDeviceModel.generateContent(capture(capturedRequest)) } returns
        OnDeviceGenerateContentResponse(
          candidates = listOf(OnDeviceCandidate("final answer", OnDeviceFinishReason.STOP)),
          modelVersion = "gemini-nano-v4",
          thoughtProcess =
            listOf(
              OnDeviceCandidate("step 1", OnDeviceFinishReason.OTHER),
              OnDeviceCandidate("step 2", OnDeviceFinishReason.STOP),
            ),
        )

      val thinkingProvider =
        OnDeviceGenerativeModelProvider(
          onDeviceModel,
          OnDeviceConfig(mode = InferenceMode.ONLY_ON_DEVICE, enableThinking = true),
        )

      val response = thinkingProvider.generateContent(prompt)

      capturedRequest.captured.enableThinking shouldBe true
      response.text shouldBe "final answer"
      response.thoughtSummary shouldBe "step 1 step 2"
    }

  @Test
  fun `generateContent throws when thinking is enabled but thinking mode is not available`(): Unit =
    runBlocking {
      coEvery { onDeviceModel.isAvailable() } returns true
      coEvery { onDeviceModel.isThinkingModeAvailable() } returns false

      val thinkingProvider =
        OnDeviceGenerativeModelProvider(
          onDeviceModel,
          OnDeviceConfig(mode = InferenceMode.ONLY_ON_DEVICE, enableThinking = true),
        )

      val exception = shouldThrow<FirebaseAIException> { thinkingProvider.generateContent(prompt) }
      exception.cause!!::class shouldBe FirebaseAIOnDeviceNotAvailableException::class
    }

  @Test
  fun `generateContentStream maps thoughtProcess chunks and response text chunks`(): Unit =
    runBlocking {
      coEvery { onDeviceModel.isAvailable() } returns true
      coEvery { onDeviceModel.isThinkingModeAvailable() } returns true
      val thoughtChunk =
        OnDeviceGenerateContentResponse(
          candidates = emptyList(),
          thoughtProcess =
            listOf(
              OnDeviceCandidate("thinking 1...", OnDeviceFinishReason.OTHER),
              OnDeviceCandidate("thinking 2...", OnDeviceFinishReason.OTHER),
            ),
        )
      val answerChunk =
        OnDeviceGenerateContentResponse(
          candidates = listOf(OnDeviceCandidate("streamed answer", OnDeviceFinishReason.STOP)),
          thoughtProcess = listOf(OnDeviceCandidate("done thinking", OnDeviceFinishReason.STOP)),
        )
      every { onDeviceModel.generateContentStream(any()) } returns flowOf(thoughtChunk, answerChunk)

      val thinkingProvider =
        OnDeviceGenerativeModelProvider(
          onDeviceModel,
          OnDeviceConfig(mode = InferenceMode.ONLY_ON_DEVICE, enableThinking = true),
        )

      val emissions = mutableListOf<com.google.firebase.ai.type.GenerateContentResponse>()
      thinkingProvider.generateContentStream(prompt).collect { emissions.add(it) }

      emissions.size shouldBe 2
      emissions[0].candidates.size shouldBe 1
      emissions[0].candidates[0].content.role shouldBe "model"
      emissions[0].thoughtSummary shouldBe "thinking 1... thinking 2..."
      emissions[0].text shouldBe null
      emissions[1].candidates[0].content.role shouldBe "model"
      emissions[1].thoughtSummary shouldBe "done thinking"
      emissions[1].text shouldBe "streamed answer"
    }

  @Test
  fun `generateContent includes tools and maps functionCalls to response`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    coEvery { onDeviceModel.isFunctionCallingAvailable() } returns true
    val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
    coEvery { onDeviceModel.generateContent(capture(capturedRequest)) } returns
      OnDeviceGenerateContentResponse(
        candidates =
          listOf(
            OnDeviceCandidate(
              text = "",
              finishReason = OnDeviceFinishReason.STOP,
              functionCalls =
                listOf(
                  OnDeviceFunctionCallPart(
                    name = "fetchWeather",
                    args = mapOf("city" to "London"),
                    id = "call-123",
                  )
                ),
            )
          ),
        modelVersion = "gemini-nano",
      )

    val weatherTool =
      Tool.functionDeclarations(
        listOf(
          FunctionDeclaration(
            name = "fetchWeather",
            description = "Fetches weather for a city",
            parameters = mapOf("city" to Schema.string("City name")),
          )
        )
      )

    val functionProvider =
      OnDeviceGenerativeModelProvider(
        onDeviceModel = onDeviceModel,
        onDeviceConfig = OnDeviceConfig(mode = InferenceMode.ONLY_ON_DEVICE),
        tools = listOf(weatherTool),
      )

    val response = functionProvider.generateContent(prompt)

    capturedRequest.captured.tools.shouldHaveSize(1)
    val tool = capturedRequest.captured.tools.first()
    tool.name shouldBe "fetchWeather"
    tool.description shouldBe "Fetches weather for a city"
    tool.parameters?.type shouldBe "OBJECT"

    response.functionCalls shouldHaveSize 1
    val functionCall = response.functionCalls.first()
    functionCall.name shouldBe "fetchWeather"
    functionCall.args["city"] shouldBe JsonPrimitive("London")
    functionCall.id shouldBe "call-123"
  }

  @Test
  fun `generateContent throws when function calling is not available`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    coEvery { onDeviceModel.isFunctionCallingAvailable() } returns false

    val weatherTool =
      Tool.functionDeclarations(
        listOf(
          FunctionDeclaration(
            name = "fetchWeather",
            description = "Fetches weather",
            parameters = mapOf("city" to Schema.string("City name")),
          )
        )
      )

    val functionProvider =
      OnDeviceGenerativeModelProvider(
        onDeviceModel = onDeviceModel,
        onDeviceConfig = OnDeviceConfig(mode = InferenceMode.ONLY_ON_DEVICE),
        tools = listOf(weatherTool),
      )

    val exception = shouldThrow<FirebaseAIException> { functionProvider.generateContent(prompt) }
    exception.cause!!::class shouldBe FirebaseAIOnDeviceNotAvailableException::class
  }

  @Test
  fun `generateContent throws when tools contain unsupported non-function tools`(): Unit =
    runBlocking {
      coEvery { onDeviceModel.isAvailable() } returns true

      val searchTool = Tool.googleSearch()

      val functionProvider =
        OnDeviceGenerativeModelProvider(
          onDeviceModel = onDeviceModel,
          onDeviceConfig = OnDeviceConfig(mode = InferenceMode.ONLY_ON_DEVICE),
          tools = listOf(searchTool),
        )

      val exception = shouldThrow<FirebaseAIException> { functionProvider.generateContent(prompt) }
      exception.cause!!::class shouldBe FirebaseAIOnDeviceNotAvailableException::class
    }

  @Test
  fun `generateContent with multi-turn prompt containing FunctionCallPart and FunctionResponsePart`():
    Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    coEvery { onDeviceModel.isFunctionCallingAvailable() } returns true
    val capturedRequest = slot<com.google.firebase.ai.ondevice.interop.GenerateContentRequest>()
    coEvery { onDeviceModel.generateContent(capture(capturedRequest)) } returns
      OnDeviceGenerateContentResponse(
        candidates = listOf(OnDeviceCandidate("The weather is sunny", OnDeviceFinishReason.STOP)),
        modelVersion = "gemini-nano",
      )

    val multiTurnPrompt =
      listOf(
        Content(
          role = "model",
          parts =
            listOf(
              FunctionCallPart(
                name = "fetchWeather",
                args = mapOf("city" to JsonPrimitive("London")),
                id = "call-123",
              )
            ),
        ),
        Content(
          role = "user",
          parts =
            listOf(
              FunctionResponsePart(
                name = "fetchWeather",
                response = buildJsonObject { put("condition", "sunny") },
                id = "call-123",
              )
            ),
        ),
      )

    val weatherTool =
      Tool.functionDeclarations(
        listOf(
          FunctionDeclaration(
            name = "fetchWeather",
            description = "Fetches weather",
            parameters = mapOf("city" to Schema.string("City name")),
          )
        )
      )

    val functionProvider =
      OnDeviceGenerativeModelProvider(
        onDeviceModel = onDeviceModel,
        onDeviceConfig = OnDeviceConfig(mode = InferenceMode.ONLY_ON_DEVICE),
        tools = listOf(weatherTool),
      )

    val response = functionProvider.generateContent(multiTurnPrompt)

    val contents = capturedRequest.captured.contents
    contents shouldHaveSize 2
    contents[0].role shouldBe OnDeviceContent.Role.MODEL
    val callPart = contents[0].parts.single() as OnDeviceFunctionCallPart
    callPart.name shouldBe "fetchWeather"
    callPart.args shouldBe mapOf("city" to "London")
    callPart.id shouldBe "call-123"

    contents[1].role shouldBe OnDeviceContent.Role.USER
    val responsePart = contents[1].parts.single() as OnDeviceFunctionResponsePart
    responsePart.name shouldBe "fetchWeather"
    responsePart.response shouldBe mapOf("condition" to "sunny")
    responsePart.id shouldBe "call-123"

    response.text shouldBe "The weather is sunny"
    response.candidates.first().content.role shouldBe "model"
  }

  @Test
  fun `generateContentStream maps functionCalls in streamed response`(): Unit = runBlocking {
    coEvery { onDeviceModel.isAvailable() } returns true
    coEvery { onDeviceModel.isFunctionCallingAvailable() } returns true

    val functionCallChunk =
      OnDeviceGenerateContentResponse(
        candidates =
          listOf(
            OnDeviceCandidate(
              text = "",
              finishReason = OnDeviceFinishReason.STOP,
              functionCalls =
                listOf(
                  OnDeviceFunctionCallPart(
                    name = "fetchWeather",
                    args = mapOf("city" to "London"),
                    id = "call-123",
                  )
                ),
            )
          ),
        modelVersion = "gemini-nano",
      )

    every { onDeviceModel.generateContentStream(any()) } returns flowOf(functionCallChunk)

    val weatherTool =
      Tool.functionDeclarations(
        listOf(
          FunctionDeclaration(
            name = "fetchWeather",
            description = "Fetches weather",
            parameters = mapOf("city" to Schema.string("City name")),
          )
        )
      )

    val functionProvider =
      OnDeviceGenerativeModelProvider(
        onDeviceModel = onDeviceModel,
        onDeviceConfig = OnDeviceConfig(mode = InferenceMode.ONLY_ON_DEVICE),
        tools = listOf(weatherTool),
      )

    val emissions = mutableListOf<com.google.firebase.ai.type.GenerateContentResponse>()
    functionProvider.generateContentStream(prompt).collect { emissions.add(it) }

    emissions shouldHaveSize 1
    emissions[0].functionCalls shouldHaveSize 1
    val call = emissions[0].functionCalls.first()
    call.name shouldBe "fetchWeather"
    call.args["city"] shouldBe JsonPrimitive("London")
    call.id shouldBe "call-123"
  }
}
