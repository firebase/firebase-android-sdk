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
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Test

@OptIn(PublicPreviewAPI::class)
internal class FunctionResponsePartTest {

  private val sampleResponse = JsonObject(mapOf("forecast" to JsonPrimitive("Sunny, 68F")))

  @Test
  fun `FunctionResponsePart omits scheduling when null`() {
    val part = FunctionResponsePart(name = "get_weather", response = sampleResponse, id = "call_1")

    part.scheduling.shouldBeNull()

    val toolResponseJson =
      JSON.parseToJsonElement(JSON.encodeToString(part.toInternalFunctionResponse())).jsonObject
    ("scheduling" in toolResponseJson) shouldBe false

    val defaultJson =
      Json.parseToJsonElement(Json.encodeToString(part.toInternalFunctionResponse())).jsonObject
    ("scheduling" in defaultJson) shouldBe false

    val partJson =
      JSON.parseToJsonElement(JSON.encodeToString(part.toInternal()))
        .jsonObject["functionResponse"]!!
        .jsonObject
    ("scheduling" in partJson) shouldBe false
  }

  @Test
  fun `FunctionResponsePart omits scheduling when explicitly null`() {
    val part =
      FunctionResponsePart(
        name = "get_weather",
        response = sampleResponse,
        id = "call_1",
        scheduling = null,
      )

    part.scheduling.shouldBeNull()

    val toolResponseJson =
      JSON.parseToJsonElement(JSON.encodeToString(part.toInternalFunctionResponse())).jsonObject
    ("scheduling" in toolResponseJson) shouldBe false

    val partJson =
      JSON.parseToJsonElement(JSON.encodeToString(part.toInternal()))
        .jsonObject["functionResponse"]!!
        .jsonObject
    ("scheduling" in partJson) shouldBe false
  }

  @Test
  fun `FunctionResponsePart serializes each FunctionResponseScheduling wire value`() {
    FunctionResponseScheduling.SILENT.ordinal shouldBe 0
    FunctionResponseScheduling.WHEN_IDLE.ordinal shouldBe 1
    FunctionResponseScheduling.INTERRUPT.ordinal shouldBe 2

    val cases =
      listOf(
        FunctionResponseScheduling.SILENT to "SILENT",
        FunctionResponseScheduling.WHEN_IDLE to "WHEN_IDLE",
        FunctionResponseScheduling.INTERRUPT to "INTERRUPT",
      )

    for ((scheduling, expectedWire) in cases) {
      val part =
        FunctionResponsePart(
          name = "get_weather",
          response = sampleResponse,
          id = "call_1",
          scheduling = scheduling,
        )

      part.scheduling shouldBe scheduling

      val expectedLiveJson =
        """
        {
          "name": "get_weather",
          "response": {
            "forecast": "Sunny, 68F"
          },
          "id": "call_1",
          "parts": [],
          "scheduling": "$expectedWire"
        }
        """
          .trimIndent()
      JSON.encodeToString(part.toInternalFunctionResponse()).shouldEqualJson(expectedLiveJson)

      val expectedPartJson =
        """
        {
          "functionResponse": {
            "name": "get_weather",
            "response": {
              "forecast": "Sunny, 68F"
            },
            "id": "call_1",
            "scheduling": "$expectedWire"
          },
          "thought": false
        }
        """
          .trimIndent()
      JSON.encodeToString(part.toInternal()).shouldEqualJson(expectedPartJson)
    }
  }

  @Test
  fun `FunctionResponsePart normalizeAgainstCall preserves scheduling`() {
    val call =
      FunctionCallPart(
        name = "get_weather",
        args = mapOf("city" to JsonPrimitive("Seattle")),
        id = "call_42",
      )

    val scheduled =
      FunctionResponsePart(
        name = "",
        response = sampleResponse,
        id = null,
        parts = listOf(TextPart("extra")),
        scheduling = FunctionResponseScheduling.INTERRUPT,
      )
    val normalized = scheduled.normalizeAgainstCall(call)

    normalized.name shouldBe "get_weather"
    normalized.id shouldBe "call_42"
    normalized.response shouldBe sampleResponse
    normalized.parts.size shouldBe 1
    normalized.scheduling shouldBe FunctionResponseScheduling.INTERRUPT

    val unscheduled = FunctionResponsePart(name = "", response = sampleResponse)
    unscheduled.normalizeAgainstCall(call).scheduling.shouldBeNull()
  }

  @Test
  fun `FunctionResponsePart createWithThinking keeps scheduling null`() {
    val part =
      FunctionResponsePart.createWithThinking(
        name = "get_weather",
        response = sampleResponse,
        id = "call_1",
        parts = emptyList(),
        isThought = true,
        thoughtSignature = "sig",
      )

    part.isThought shouldBe true
    part.thoughtSignature shouldBe "sig"
    part.scheduling.shouldBeNull()
  }

  @Test
  fun `FunctionResponsePart Internal deserializes scheduling and maps unspecified or unknown to null`() {
    val withScheduling =
      """
      {
        "functionResponse": {
          "name": "get_weather",
          "response": {"forecast": "Sunny"},
          "id": "call_1",
          "scheduling": "WHEN_IDLE"
        }
      }
      """
        .trimIndent()
    val decoded = JSON.decodeFromString<InternalPart>(withScheduling).toPublic()
    decoded.shouldBeInstanceOf<FunctionResponsePart>()
    decoded.scheduling shouldBe FunctionResponseScheduling.WHEN_IDLE

    FunctionResponseScheduling.Internal.UNSPECIFIED.toPublic().shouldBeNull()

    val withUnspecified =
      """
      {
        "functionResponse": {
          "name": "get_weather",
          "response": {"forecast": "Sunny"},
          "scheduling": "SCHEDULING_UNSPECIFIED"
        }
      }
      """
        .trimIndent()
    val decodedUnspecified = JSON.decodeFromString<InternalPart>(withUnspecified).toPublic()
    decodedUnspecified.shouldBeInstanceOf<FunctionResponsePart>()
    decodedUnspecified.scheduling.shouldBeNull()

    val withUnknown =
      """
      {
        "functionResponse": {
          "name": "get_weather",
          "response": {"forecast": "Sunny"},
          "scheduling": "FUTURE_SCHEDULING"
        }
      }
      """
        .trimIndent()
    val decodedUnknown = JSON.decodeFromString<InternalPart>(withUnknown).toPublic()
    decodedUnknown.shouldBeInstanceOf<FunctionResponsePart>()
    decodedUnknown.scheduling.shouldBeNull()
  }
}
