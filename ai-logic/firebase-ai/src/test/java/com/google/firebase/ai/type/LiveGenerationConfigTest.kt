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

import com.google.firebase.ai.common.JSON
import io.kotest.assertions.json.shouldEqualJson
import io.kotest.matchers.shouldBe
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import org.junit.Test

@OptIn(PublicPreviewAPI::class)
internal class LiveGenerationConfigTest {

  @Test
  fun `LiveGenerationConfig with SpeechConfig voice only`() {
    val config = liveGenerationConfig { speechConfig = SpeechConfig(voice = Voice("Charon")) }

    val expectedJson =
      """
      {
        "speechConfig": {
          "voiceConfig": {
            "prebuiltVoiceConfig": {
              "voiceName": "Charon"
            }
          }
        }
      }
      """
        .trimIndent()

    JSON.encodeToString(config.toInternal()).shouldEqualJson(expectedJson)
  }

  @Test
  fun `LiveGenerationConfig with SpeechConfig voice and languageCode`() {
    val config = liveGenerationConfig {
      speechConfig = SpeechConfig(voice = Voice("Charon"), languageCode = "en-US")
    }

    val expectedJson =
      """
      {
        "speechConfig": {
          "languageCode": "en-US",
          "voiceConfig": {
            "prebuiltVoiceConfig": {
              "voiceName": "Charon"
            }
          }
        }
      }
      """
        .trimIndent()

    JSON.encodeToString(config.toInternal()).shouldEqualJson(expectedJson)
  }

  @Test
  fun `LiveGenerationConfig omits thinkingConfig when null`() {
    val config = liveGenerationConfig { responseModality = ResponseModality.AUDIO }

    val encoded = JSON.parseToJsonElement(JSON.encodeToString(config.toInternal())).jsonObject
    ("thinkingConfig" in encoded) shouldBe false

    val expectedJson =
      """
      {
        "responseModalities": ["AUDIO"]
      }
      """
        .trimIndent()
    JSON.encodeToString(config.toInternal()).shouldEqualJson(expectedJson)
  }

  @Test
  fun `LiveGenerationConfig DSL serializes thinkingConfig`() {
    val config = liveGenerationConfig {
      responseModality = ResponseModality.AUDIO
      speechConfig = SpeechConfig(voice = Voice("Puck"))
      thinkingConfig = thinkingConfig {
        thinkingLevel = ThinkingLevel.MEDIUM
        includeThoughts = true
      }
    }

    val expectedJson =
      """
      {
        "responseModalities": ["AUDIO"],
        "speechConfig": {
          "voiceConfig": {
            "prebuiltVoiceConfig": {
              "voiceName": "Puck"
            }
          }
        },
        "thinkingConfig": {
          "thinkingLevel": "MEDIUM",
          "includeThoughts": true
        }
      }
      """
        .trimIndent()

    JSON.encodeToString(config.toInternal()).shouldEqualJson(expectedJson)
  }

  @Test
  fun `LiveGenerationConfig Builder setThinkingConfig serializes thinkingConfig and supports null reset`() {
    val tc = ThinkingConfig.Builder().setThinkingLevel(ThinkingLevel.HIGH).build()
    val config =
      LiveGenerationConfig.Builder()
        .setResponseModality(ResponseModality.AUDIO)
        .setThinkingConfig(tc)
        .build()

    val expectedJson =
      """
      {
        "responseModalities": ["AUDIO"],
        "thinkingConfig": {
          "thinkingLevel": "HIGH"
        }
      }
      """
        .trimIndent()
    JSON.encodeToString(config.toInternal()).shouldEqualJson(expectedJson)

    val cleared =
      LiveGenerationConfig.Builder()
        .setResponseModality(ResponseModality.AUDIO)
        .setThinkingConfig(tc)
        .setThinkingConfig(null)
        .build()
    val clearedEncoded =
      JSON.parseToJsonElement(JSON.encodeToString(cleared.toInternal())).jsonObject
    ("thinkingConfig" in clearedEncoded) shouldBe false
  }

  @Test
  fun `LiveClientSetupMessage serializes thinkingConfig`() {
    val config = liveGenerationConfig {
      responseModality = ResponseModality.AUDIO
      thinkingConfig = thinkingConfig {
        thinkingLevel = ThinkingLevel.LOW
        includeThoughts = true
      }
    }
    val setup =
      LiveClientSetupMessage(
          model = "my-model",
          generationConfig = config.toInternal(),
          tools = null,
          systemInstruction = null,
          inputAudioTranscription = null,
          outputAudioTranscription = null,
          sessionResumption = null,
          contextWindowCompression = null,
          realtimeInputConfig = null,
        )
        .toInternal()

    val expectedJson =
      """
      {
        "setup": {
          "model": "my-model",
          "generationConfig": {
            "responseModalities": ["AUDIO"],
            "thinkingConfig": {
              "thinkingLevel": "LOW",
              "includeThoughts": true
            }
          }
        }
      }
      """
        .trimIndent()

    JSON.encodeToString(setup).shouldEqualJson(expectedJson)
  }

  @Test
  fun `LiveClientSetupMessage serializes function declaration behavior`() {
    val config = liveGenerationConfig { responseModality = ResponseModality.AUDIO }
    val tool =
      Tool.functionDeclarations(
        listOf(
          FunctionDeclaration(
            name = "get_weather",
            description = "Gets the weather.",
            parameters = mapOf("city" to Schema.string("City name")),
            behavior = LiveFunctionBehavior.NON_BLOCKING,
          )
        )
      )
    val setup =
      LiveClientSetupMessage(
          model = "my-model",
          generationConfig = config.toInternal(),
          tools = listOf(tool.toInternal()),
          systemInstruction = null,
          inputAudioTranscription = null,
          outputAudioTranscription = null,
          sessionResumption = null,
          contextWindowCompression = null,
          realtimeInputConfig = null,
        )
        .toInternal()

    val expectedJson =
      """
      {
        "setup": {
          "model": "my-model",
          "generationConfig": {
            "responseModalities": ["AUDIO"]
          },
          "tools": [
            {
              "functionDeclarations": [
                {
                  "name": "get_weather",
                  "description": "Gets the weather.",
                  "parameters": {
                    "type": "OBJECT",
                    "properties": {
                      "city": {
                        "type": "STRING",
                        "description": "City name"
                      }
                    },
                    "required": ["city"]
                  },
                  "behavior": "NON_BLOCKING"
                }
              ]
            }
          ]
        }
      }
      """
        .trimIndent()

    JSON.encodeToString(setup).shouldEqualJson(expectedJson)
  }
}
