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

package com.google.firebase.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.ai.type.FinishReason
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.UrlRetrievalStatus
import com.google.firebase.ai.util.goldenDevAPIUnaryFile
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.ktor.http.HttpStatusCode
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
internal class DevAPIUnarySnapshotTests {
  private val testTimeout = 5.seconds

  @Test
  fun `short reply`() =
    goldenDevAPIUnaryFile("unary-success-basic-reply-short.json") {
      withTimeout(testTimeout) {
        val response = model.generateContent("prompt")

        response.candidates.shouldNotBeEmpty()
        response.candidates.first().finishReason shouldBe FinishReason.STOP
        response.candidates.first().content.parts.shouldNotBeEmpty()
        response.modelVersion shouldStartWith "gemini-"
      }
    }

  @Test
  fun `only prompt feedback reply`() =
    goldenDevAPIUnaryFile("unary-failure-only-prompt-feedback.json") {
      withTimeout(testTimeout) {
        val response = model.generateContent("prompt")

        response.candidates.shouldBeEmpty()

        // Check response from accessors
        response.text.shouldBeNull()
        response.functionCalls.shouldBeEmpty()
        response.inlineDataParts.shouldBeEmpty()
      }
    }

  @Test
  fun `long reply`() =
    goldenDevAPIUnaryFile("unary-success-basic-reply-long.json") {
      withTimeout(testTimeout) {
        val response = model.generateContent("prompt")

        response.candidates.shouldNotBeEmpty()
        response.candidates.first().finishReason shouldBe FinishReason.STOP
        response.candidates.first().content.parts.shouldNotBeEmpty()
        response.modelVersion shouldStartWith "gemini-"
      }
    }

  @Test
  fun `citation returns correctly`() =
    goldenDevAPIUnaryFile("unary-success-citations.json") {
      withTimeout(testTimeout) {
        val response = model.generateContent("prompt")

        response.candidates.shouldNotBeEmpty()
        response.candidates.first().citationMetadata?.citations?.size shouldBe 4
        response.candidates.first().citationMetadata?.citations?.forEach {
          it.startIndex.shouldNotBeNull()
          it.endIndex.shouldNotBeNull()
        }
        response.modelVersion shouldStartWith "gemini-"
      }
    }

  @Test
  fun `response blocked for safety`() =
    goldenDevAPIUnaryFile("unary-failure-finish-reason-safety.txt") {
      withTimeout(testTimeout) {
        shouldThrow<ResponseStoppedException> { model.generateContent("prompt") } should
          {
            it.response.candidates[0].finishReason shouldBe FinishReason.SAFETY
          }
      }
    }

  @Test
  fun `invalid api key`() =
    goldenDevAPIUnaryFile("unary-failure-api-key.json", HttpStatusCode.BadRequest) {
      withTimeout(testTimeout) {
        shouldThrow<InvalidAPIKeyException> { model.generateContent("prompt") }
      }
    }

  @Test
  fun `unknown model`() =
    goldenDevAPIUnaryFile("unary-failure-unknown-model.json", HttpStatusCode.NotFound) {
      withTimeout(testTimeout) { shouldThrow<ServerException> { model.generateContent("prompt") } }
    }

  // This test case can be removed once b/422779395 is
  // fixed.
  @Test
  fun `google search grounding empty grounding chunks`() =
    goldenDevAPIUnaryFile("unary-success-google-search-grounding-empty-grounding-chunks.json") {
      withTimeout(testTimeout) {
        val response = model.generateContent("prompt")

        response.candidates.shouldNotBeEmpty()
        val candidate = response.candidates.first()
        val groundingMetadata = candidate.groundingMetadata
        groundingMetadata.shouldNotBeNull()

        groundingMetadata.groundingChunks.shouldNotBeEmpty()
        groundingMetadata.groundingChunks.forEach { it.web.shouldBeNull() }
        response.modelVersion shouldStartWith "gemini-"
      }
    }

  @OptIn(PublicPreviewAPI::class)
  @Test
  fun `url context`() =
    goldenDevAPIUnaryFile("unary-success-url-context.json") {
      withTimeout(testTimeout) {
        val response = model.generateContent("prompt")

        response.candidates.shouldNotBeEmpty()
        val candidate = response.candidates.first()

        val urlContextMetadata = candidate.urlContextMetadata
        urlContextMetadata.shouldNotBeNull()

        urlContextMetadata.urlMetadata.shouldNotBeEmpty()
        urlContextMetadata.urlMetadata.shouldHaveSize(1)
        urlContextMetadata.urlMetadata[0].retrievedUrl.shouldBe("https://berkshirehathaway.com")
        urlContextMetadata.urlMetadata[0].urlRetrievalStatus.shouldBe(UrlRetrievalStatus.SUCCESS)

        val groundingMetadata = candidate.groundingMetadata
        groundingMetadata.shouldNotBeNull()

        groundingMetadata.groundingChunks.shouldNotBeEmpty()
        groundingMetadata.groundingChunks.forEach { it.web.shouldNotBeNull() }
        groundingMetadata.groundingSupports.shouldHaveSize(4)

        val usageMetadata = response.usageMetadata

        usageMetadata.shouldNotBeNull()
        usageMetadata.toolUsePromptTokenCount.shouldBeGreaterThan(0)
        usageMetadata.toolUsePromptTokensDetails.shouldHaveSize(1)
      }
    }

  @OptIn(PublicPreviewAPI::class)
  @Test
  fun `url context mixed validity`() =
    goldenDevAPIUnaryFile("unary-success-url-context-mixed-validity.json") {
      withTimeout(testTimeout) {
        val response = model.generateContent("prompt")

        response.candidates.shouldNotBeEmpty()
        val candidate = response.candidates.first()

        val urlContextMetadata = candidate.urlContextMetadata
        urlContextMetadata.shouldNotBeNull()

        urlContextMetadata.urlMetadata.shouldNotBeEmpty()
        urlContextMetadata.urlMetadata.shouldHaveSize(3)
        urlContextMetadata.urlMetadata[0]
          .retrievedUrl
          .shouldBe("https://a-completely-non-existent-url-for-testing.org")
        urlContextMetadata.urlMetadata[0].urlRetrievalStatus.shouldBe(UrlRetrievalStatus.ERROR)
        urlContextMetadata.urlMetadata[1].retrievedUrl.shouldBe("https://ai.google.dev")
        urlContextMetadata.urlMetadata[1].urlRetrievalStatus.shouldBe(UrlRetrievalStatus.SUCCESS)

        val groundingMetadata = candidate.groundingMetadata
        groundingMetadata.shouldNotBeNull()

        groundingMetadata.groundingChunks.shouldNotBeEmpty()
        groundingMetadata.groundingChunks.forEach { it.web.shouldNotBeNull() }
        groundingMetadata.groundingSupports.shouldHaveSize(3)

        val usageMetadata = response.usageMetadata

        usageMetadata.shouldNotBeNull()
        usageMetadata.toolUsePromptTokenCount.shouldBeGreaterThan(0)
        usageMetadata.toolUsePromptTokensDetails.shouldHaveSize(1)
      }
    }

  @Test
  fun `thinking function call and thought signature`() =
    goldenDevAPIUnaryFile("unary-success-thinking-function-call-thought-summary-signature.json") {
      withTimeout(testTimeout) {
        val response = model.generateContent("prompt")

        response.candidates.isNotEmpty()
        response.thoughtSummary.shouldNotBeNull()
        response.thoughtSummary?.isNotEmpty()
        response.functionCalls.isNotEmpty()
        response.functionCalls.first().let {
          it.thoughtSignature.shouldNotBeNull()
          it.thoughtSignature.isNotEmpty()
        }
        // There's no text in the response
        response.text.shouldBeNull()
      }
    }

  @Test
  fun `failure with finish message and no content returns correctly`() =
    goldenDevAPIUnaryFile("unary-failure-with-message-no-content.json") {
      withTimeout(testTimeout) {
        shouldThrow<ResponseStoppedException> { model.generateContent("prompt") } should
          {
            val response = it.response
            response.candidates.shouldNotBeEmpty()
            val candidate = response.candidates.first()
            candidate.finishReason shouldBe FinishReason.OTHER
            candidate.finishMessage shouldBe
              "Model failed to generate content due to internal error."
          }
      }
    }
}
