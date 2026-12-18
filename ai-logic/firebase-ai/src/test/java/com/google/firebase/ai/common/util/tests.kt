/*
 * Copyright 2024 Google LLC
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

@file:Suppress("DEPRECATION") // a replacement for our purposes has not been published yet

package com.google.firebase.ai.common.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.common.APIController
import com.google.firebase.ai.common.JSON
import com.google.firebase.ai.type.Candidate
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerateContentResponse
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.TextPart
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.mockito.Mockito

private val TEST_CLIENT_ID = "genai-android/test"
private val TEST_APP_ID = "1:android:12345"
private val TEST_VERSION = 1
internal const val TEST_MODEL_NAME = "gemini-3.5-flash"

internal fun prepareStreamingResponse(
  response: List<GenerateContentResponse.Internal>
): List<ByteArray> = response.map { "data: ${JSON.encodeToString(it)}$SSE_SEPARATOR".toByteArray() }

@OptIn(PublicPreviewAPI::class)
internal fun createResponses(vararg text: String): List<GenerateContentResponse.Internal> {
  val candidates = text.map {
    Candidate.Internal(Content.Internal(parts = listOf(TextPart.Internal(it))))
  }

  return candidates.map { GenerateContentResponse.Internal(candidates = listOf(it)) }
}

/**
 * Wrapper around common instances needed in tests.
 *
 * @param channel A [ByteChannel] for sending responses through the mock HTTP engine
 * @param apiController A [APIController] that consumes the [channel]
 * @see commonTest
 * @see send
 */
internal data class CommonTestScope(val channel: ByteChannel, val apiController: APIController)

/** A test that runs under a [CommonTestScope]. */
internal typealias CommonTest = suspend CommonTestScope.() -> Unit

/**
 * Common test block for providing a [CommonTestScope] during tests.
 *
 * Example usage:
 * ```
 * @Test
 * fun `(generateContent) generates a proper response`() = commonTest {
 *   val request = createRequest("say something nice")
 *   val response = createResponse("The world is a beautiful place!")
 *
 *   channel.send(prepareResponse(response))
 *
 *   withTimeout(testTimeout) {
 *     val data = controller.generateContent(request)
 *     data.candidates.shouldNotBeEmpty()
 *   }
 * }
 * ```
 *
 * @param status An optional [HttpStatusCode] to return as a response
 * @param requestOptions Optional [RequestOptions] to utilize in the underlying controller
 * @param block The test contents themselves, with the [CommonTestScope] implicitly provided
 * @see CommonTestScope
 */
internal fun commonTest(
  status: HttpStatusCode = HttpStatusCode.OK,
  requestOptions: RequestOptions = RequestOptions(),
  block: CommonTest,
) = doBlocking {
  val mockFirebaseApp = Mockito.mock<FirebaseApp>()
  val context = ApplicationProvider.getApplicationContext<Context>()
  Mockito.`when`(mockFirebaseApp.isDataCollectionDefaultEnabled).thenReturn(false)
  Mockito.`when`(mockFirebaseApp.applicationContext).thenReturn(context)

  val channel = ByteChannel(autoFlush = true)
  val apiController =
    APIController(
      "super_cool_test_key",
      TEST_MODEL_NAME,
      requestOptions,
      MockEngine {
        respond(channel, status, headersOf(HttpHeaders.ContentType, "application/json"))
      },
      TEST_CLIENT_ID,
      mockFirebaseApp,
      TEST_VERSION,
      TEST_APP_ID,
      null,
    )
  CommonTestScope(channel, apiController).block()
}

/**
 * Runs the given [block] using [runBlocking] on the current thread for side effect.
 *
 * Using this function is like [runBlocking] with default context (which runs the given block on the
 * calling thread) but forces the return type to be `Unit`, which is helpful when implementing
 * suspending tests as expression functions:
 * ```
 * @Test
 * fun myTest() = doBlocking {...}
 * ```
 */
internal fun doBlocking(block: suspend CoroutineScope.() -> Unit) {
  runBlocking(block = block)
}
