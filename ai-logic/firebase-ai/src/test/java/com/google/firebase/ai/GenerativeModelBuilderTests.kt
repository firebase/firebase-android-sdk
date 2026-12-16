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

package com.google.firebase.ai

import android.content.Context
import android.net.ConnectivityManager
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.common.util.TEST_MODEL_NAME
import com.google.firebase.ai.generativemodel.CloudGenerativeModelProvider
import com.google.firebase.ai.generativemodel.FallbackGenerativeModelProvider
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.PublicPreviewAPI
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.every
import io.mockk.mockk
import org.junit.Before
import org.junit.Test

@OptIn(PublicPreviewAPI::class)
internal class GenerativeModelBuilderTests {

  val firebaseApp = mockk<FirebaseApp>(relaxed = true)

  @Before
  fun setUp() {
    every { firebaseApp.options.applicationId } returns "1:12345:android:67890"
    val context = mockk<Context>(relaxed = true)
    val connectivityManager = mockk<ConnectivityManager>(relaxed = true)
    every { firebaseApp.applicationContext } returns context
    every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
  }

  @Test
  fun `getModelProvider uses hybrid suffix in PREFER_ON_DEVICE mode`() {
    val builder =
      GenerativeModel.Builder(
          modelName = TEST_MODEL_NAME,
          apiKey = "apiKey",
          firebaseApp = firebaseApp,
          useLimitedUseAppCheckTokens = false,
          generativeBackend = GenerativeBackend.googleAI(),
        )
        .apply { onDeviceConfig = OnDeviceConfig(InferenceMode.PREFER_ON_DEVICE) }

    val provider = builder.getModelProvider()

    provider.shouldBeInstanceOf<FallbackGenerativeModelProvider>()
    val fallbackModel = provider.fallbackModel

    fallbackModel.shouldBeInstanceOf<CloudGenerativeModelProvider>()
    val controller = fallbackModel.controller

    val apiClient = controller.apiClient
    apiClient shouldContain " hybrid"
  }

  @Test
  fun `getModelProvider uses hybrid suffix in PREFER_IN_CLOUD mode`() {
    val builder =
      GenerativeModel.Builder(
          modelName = TEST_MODEL_NAME,
          apiKey = "apiKey",
          firebaseApp = firebaseApp,
          useLimitedUseAppCheckTokens = false,
          generativeBackend = GenerativeBackend.googleAI(),
        )
        .apply { onDeviceConfig = OnDeviceConfig(InferenceMode.PREFER_IN_CLOUD) }

    val provider = builder.getModelProvider()

    provider.shouldBeInstanceOf<FallbackGenerativeModelProvider>()
    val defaultModel = provider.defaultModel

    defaultModel.shouldBeInstanceOf<CloudGenerativeModelProvider>()
    val controller = defaultModel.controller

    val apiClient = controller.apiClient
    apiClient shouldContain " hybrid"
  }

  @Test
  fun `getModelProvider does NOT use hybrid suffix in ONLY_IN_CLOUD mode`() {
    val builder =
      GenerativeModel.Builder(
          modelName = TEST_MODEL_NAME,
          apiKey = "apiKey",
          firebaseApp = firebaseApp,
          useLimitedUseAppCheckTokens = false,
          generativeBackend = GenerativeBackend.googleAI(),
        )
        .apply { onDeviceConfig = OnDeviceConfig.IN_CLOUD }

    val provider = builder.getModelProvider()

    provider.shouldBeInstanceOf<CloudGenerativeModelProvider>()
    val controller = provider.controller

    val apiClient = controller.apiClient
    apiClient shouldNotContain " hybrid"
  }

  @Test
  fun `getModelProvider falls back to cloud when non-text response modalities are requested in PREFER_ON_DEVICE mode`() {
    val builder =
      GenerativeModel.Builder(
          modelName = TEST_MODEL_NAME,
          apiKey = "apiKey",
          firebaseApp = firebaseApp,
          useLimitedUseAppCheckTokens = false,
          generativeBackend = GenerativeBackend.googleAI(),
        )
        .apply {
          onDeviceConfig = OnDeviceConfig(InferenceMode.PREFER_ON_DEVICE)
          generationConfig =
            com.google.firebase.ai.type.generationConfig {
              responseModalities = listOf(com.google.firebase.ai.type.ResponseModality.IMAGE)
            }
        }

    val provider = builder.getModelProvider()

    provider.shouldBeInstanceOf<CloudGenerativeModelProvider>()
  }

  @Test
  fun `getModelProvider uses fallback provider when only text response modality is requested in PREFER_ON_DEVICE mode`() {
    val builder =
      GenerativeModel.Builder(
          modelName = TEST_MODEL_NAME,
          apiKey = "apiKey",
          firebaseApp = firebaseApp,
          useLimitedUseAppCheckTokens = false,
          generativeBackend = GenerativeBackend.googleAI(),
        )
        .apply {
          onDeviceConfig = OnDeviceConfig(InferenceMode.PREFER_ON_DEVICE)
          generationConfig =
            com.google.firebase.ai.type.generationConfig {
              responseModalities = listOf(com.google.firebase.ai.type.ResponseModality.TEXT)
            }
        }

    val provider = builder.getModelProvider()

    provider.shouldBeInstanceOf<FallbackGenerativeModelProvider>()
  }

  @Test
  fun `buildOnDeviceModelProvider passes systemInstruction to OnDeviceGenerativeModelProvider`() {
    val expectedInstruction =
      com.google.firebase.ai.type.content { text("You are a helpful assistant.") }
    val mockFactory =
      mockk<com.google.firebase.ai.ondevice.interop.FirebaseAIOnDeviceGenerativeModelFactory>(
        relaxed = true
      )
    val builder =
      GenerativeModel.Builder(
          modelName = TEST_MODEL_NAME,
          apiKey = "apiKey",
          firebaseApp = firebaseApp,
          useLimitedUseAppCheckTokens = false,
          generativeBackend = GenerativeBackend.googleAI(),
        )
        .apply {
          onDeviceConfig = OnDeviceConfig(InferenceMode.ONLY_ON_DEVICE)
          onDeviceFactoryProvider = mockFactory
          systemInstruction = expectedInstruction
        }

    val provider = builder.getModelProvider()

    provider.shouldBeInstanceOf<
      com.google.firebase.ai.generativemodel.OnDeviceGenerativeModelProvider
    >()
    provider.systemInstruction shouldBe expectedInstruction
  }
}
