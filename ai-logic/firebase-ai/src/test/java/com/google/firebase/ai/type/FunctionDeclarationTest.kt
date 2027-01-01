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

import com.google.firebase.ai.common.JSON
import io.kotest.assertions.json.shouldEqualJson
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Test

internal class FunctionDeclarationTest {

  @Test
  fun `Basic FunctionDeclaration with name, description and parameters`() {
    val functionDeclaration =
      FunctionDeclaration(
        name = "isUserAGoat",
        description = "Determine if the user is subject to teleportations.",
        parameters = mapOf("userID" to Schema.string("ID of the User making the call")),
      )

    val expectedJson =
      """
      {
          "name": "isUserAGoat",
          "description": "Determine if the user is subject to teleportations.",
          "parameters": {
            "type": "OBJECT",
            "properties": {
              "userID": {
                "type": "STRING",
                "description": "ID of the User making the call"
              }
            },
            "required": [
              "userID"
            ]
          }
        }
      """
        .trimIndent()

    Json.encodeToString(functionDeclaration.toInternal()).shouldEqualJson(expectedJson)
  }

  @Test
  fun `FunctionDeclaration with optional parameters`() {
    val functionDeclaration =
      FunctionDeclaration(
        name = "isUserAGoat",
        description = "Determine if the user is subject to teleportations.",
        parameters =
          mapOf(
            "userID" to Schema.string("ID of the user making the call"),
            "userName" to Schema.string("Name of the user making the call"),
          ),
        optionalParameters = listOf("userName"),
      )

    val expectedJson =
      """
      {
          "name": "isUserAGoat",
          "description": "Determine if the user is subject to teleportations.",
          "parameters": {
            "type": "OBJECT",
            "properties": {
              "userID": {
                "type": "STRING",
                "description": "ID of the user making the call"
              },
              "userName": {
                "type": "STRING",
                "description": "Name of the user making the call"
              }
            },
            "required": [
              "userID"
            ]
          }
        }
      """
        .trimIndent()

    Json.encodeToString(functionDeclaration.toInternal()).shouldEqualJson(expectedJson)
  }

  @OptIn(PublicPreviewAPI::class)
  @Test
  fun `FunctionDeclaration omits behavior when null`() {
    val functionDeclaration =
      FunctionDeclaration(
        name = "get_weather",
        description = "Gets the weather.",
        parameters = mapOf("city" to Schema.string("City name")),
      )

    functionDeclaration.behavior.shouldBeNull()
    val encodedDefault =
      Json.parseToJsonElement(Json.encodeToString(functionDeclaration.toInternal())).jsonObject
    val encodedCommon =
      JSON.parseToJsonElement(JSON.encodeToString(functionDeclaration.toInternal())).jsonObject
    ("behavior" in encodedDefault) shouldBe false
    ("behavior" in encodedCommon) shouldBe false

    val explicitNull =
      FunctionDeclaration(
        name = "get_weather",
        description = "Gets the weather.",
        parameters = mapOf("city" to Schema.string("City name")),
        behavior = null,
      )
    explicitNull.behavior.shouldBeNull()
    val encodedExplicitNull =
      JSON.parseToJsonElement(JSON.encodeToString(explicitNull.toInternal())).jsonObject
    ("behavior" in encodedExplicitNull) shouldBe false
  }

  @OptIn(PublicPreviewAPI::class)
  @Test
  fun `FunctionDeclaration serializes each LiveFunctionBehavior wire value`() {
    LiveFunctionBehavior.BLOCKING.ordinal shouldBe 0
    LiveFunctionBehavior.NON_BLOCKING.ordinal shouldBe 1

    val cases =
      listOf(
        LiveFunctionBehavior.BLOCKING to "BLOCKING",
        LiveFunctionBehavior.NON_BLOCKING to "NON_BLOCKING",
      )

    for ((behavior, expectedWire) in cases) {
      val functionDeclaration =
        FunctionDeclaration(
          name = "get_weather",
          description = "Gets the weather.",
          parameters = mapOf("city" to Schema.string("City name")),
          behavior = behavior,
        )

      functionDeclaration.behavior shouldBe behavior

      val expectedJson =
        """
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
            "required": [
              "city"
            ]
          },
          "behavior": "$expectedWire"
        }
        """
          .trimIndent()

      JSON.encodeToString(functionDeclaration.toInternal()).shouldEqualJson(expectedJson)
    }
  }

  @Serializable private data class WeatherRequest(val city: String)

  @Serializable private data class WeatherResponse(val forecast: String)

  @OptIn(PublicPreviewAPI::class)
  @Test
  fun `AutoFunctionDeclaration with typed outputSchema serializes behavior and omits when null`() {
    val inputSchema =
      JsonSchema.obj(
        clazz = WeatherRequest::class,
        properties = mapOf("city" to JsonSchema.string(title = "city", nullable = false)),
      )
    val outputSchema =
      JsonSchema.obj(
        clazz = WeatherResponse::class,
        properties = mapOf("forecast" to JsonSchema.string(title = "forecast", nullable = false)),
      )

    val defaultAuto =
      AutoFunctionDeclaration.create(
        functionName = "get_weather",
        description = "Gets the weather.",
        inputSchema = inputSchema,
        outputSchema = outputSchema,
      ) {
        WeatherResponse("Sunny")
      }
    defaultAuto.behavior.shouldBeNull()
    val defaultJson =
      JSON.parseToJsonElement(JSON.encodeToString(defaultAuto.toInternal())).jsonObject
    ("behavior" in defaultJson) shouldBe false

    val nonBlockingAuto =
      AutoFunctionDeclaration.create(
        functionName = "get_weather",
        description = "Gets the weather.",
        inputSchema = inputSchema,
        outputSchema = outputSchema,
        behavior = LiveFunctionBehavior.NON_BLOCKING,
      ) {
        WeatherResponse("Sunny")
      }
    nonBlockingAuto.behavior shouldBe LiveFunctionBehavior.NON_BLOCKING
    val encoded =
      JSON.parseToJsonElement(JSON.encodeToString(nonBlockingAuto.toInternal())).jsonObject
    encoded["behavior"] shouldBe JsonPrimitive("NON_BLOCKING")

    val positionalAuto =
      AutoFunctionDeclaration.create(
        "get_weather",
        "Gets the weather.",
        inputSchema,
        outputSchema,
        LiveFunctionBehavior.BLOCKING,
      ) {
        WeatherResponse("Cloudy")
      }
    positionalAuto.behavior shouldBe LiveFunctionBehavior.BLOCKING
  }

  @OptIn(PublicPreviewAPI::class)
  @Test
  fun `AutoFunctionDeclaration with FunctionResponsePart output serializes behavior and omits when null`() {
    val inputSchema =
      JsonSchema.obj(
        clazz = WeatherRequest::class,
        properties = mapOf("city" to JsonSchema.string(title = "city", nullable = false)),
      )

    val blockingAuto =
      AutoFunctionDeclaration.create(
        functionName = "get_weather",
        description = "Gets the weather.",
        inputSchema = inputSchema,
        behavior = LiveFunctionBehavior.BLOCKING,
      ) {
        FunctionResponsePart("get_weather", JsonObject(emptyMap()))
      }
    blockingAuto.behavior shouldBe LiveFunctionBehavior.BLOCKING
    val encoded = JSON.parseToJsonElement(JSON.encodeToString(blockingAuto.toInternal())).jsonObject
    encoded["behavior"] shouldBe JsonPrimitive("BLOCKING")

    val nullBehaviorAuto =
      AutoFunctionDeclaration.create(
        functionName = "get_weather",
        description = "Gets the weather.",
        inputSchema = inputSchema,
        behavior = null,
      ) {
        FunctionResponsePart("get_weather", JsonObject(emptyMap()))
      }
    nullBehaviorAuto.behavior.shouldBeNull()
    val nullEncoded =
      JSON.parseToJsonElement(JSON.encodeToString(nullBehaviorAuto.toInternal())).jsonObject
    ("behavior" in nullEncoded) shouldBe false

    val positionalAuto =
      AutoFunctionDeclaration.create(
        "get_weather",
        "Gets the weather.",
        inputSchema,
        LiveFunctionBehavior.NON_BLOCKING,
      ) {
        FunctionResponsePart("get_weather", JsonObject(emptyMap()))
      }
    positionalAuto.behavior shouldBe LiveFunctionBehavior.NON_BLOCKING
  }
}
