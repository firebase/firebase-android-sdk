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
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.Test

@OptIn(PublicPreviewAPI::class)
internal class LiveServerMessageTests {

  // ===== LiveServerGoAway Deserialization Tests =====

  @Test
  fun `LiveServerGoAway with timeLeft as string`() {
    val json =
      """
      {
        "goAway": {
          "timeLeft": "57s"
        }
      }
      """
        .trimIndent()

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    val goAway = message.toPublic()

    goAway.shouldBeInstanceOf<LiveServerGoAway>()
    (goAway as LiveServerGoAway).timeLeft.shouldNotBeNull()
    goAway.timeLeft?.inWholeSeconds shouldBe 57
  }

  @Test
  fun `LiveServerGoAway with fractional seconds string`() {
    val json =
      """
      {
        "goAway": {
          "timeLeft": "1.5s"
        }
      }
      """
        .trimIndent()

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    val goAway = message.toPublic() as LiveServerGoAway

    goAway.timeLeft.shouldNotBeNull()
    goAway.timeLeft?.inWholeMilliseconds shouldBe 1500
  }

  @Test
  fun `LiveServerGoAway with null timeLeft`() {
    val json = """{"goAway": {"timeLeft": null}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    val goAway = message.toPublic()

    goAway.shouldBeInstanceOf<LiveServerGoAway>()
    (goAway as LiveServerGoAway).timeLeft.shouldBeNull()
  }

  @Test
  fun `LiveServerGoAway with missing timeLeft field`() {
    val json = """{"goAway": {}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    val goAway = message.toPublic() as LiveServerGoAway

    goAway.timeLeft.shouldBeNull()
  }

  // ===== Polymorphic Serializer Tests =====

  @Test
  fun `LiveServerMessageSerializer recognizes goAway message`() {
    val json =
      """
      {
        "goAway": {
          "timeLeft": "30s"
        }
      }
      """
        .trimIndent()

    // Should not throw SerializationException
    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    message.toPublic().shouldBeInstanceOf<LiveServerGoAway>()
  }

  @Test
  fun `LiveServerMessageSerializer returns LiveServerUnknownMessage for unrecognized message`() {
    val json = """{"unknownType": {"data": "value"}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    message.toPublic().shouldBeInstanceOf<LiveServerUnknownMessage>()
  }

  @Test
  fun `LiveServerMessageSerializer recognizes serverContent message`() {
    val json =
      """
      {
        "serverContent": {
          "modelTurn": null,
          "interrupted": false,
          "turnComplete": false
        }
      }
      """
        .trimIndent()

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    message.toPublic().shouldBeInstanceOf<LiveServerContent>()
  }

  @Test
  fun `LiveServerMessageSerializer recognizes setupComplete message`() {
    val json = """{"setupComplete": {}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    message.toPublic().shouldBeInstanceOf<LiveServerSetupComplete>()
  }

  @Test
  fun `LiveServerMessageSerializer recognizes toolCall message`() {
    val json = """{"toolCall": {"functionCalls": []}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    message.toPublic().shouldBeInstanceOf<LiveServerToolCall>()
  }

  @Test
  fun `LiveServerMessageSerializer recognizes toolCallCancellation message`() {
    val json = """{"toolCallCancellation": {"functionIds": []}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    message.toPublic().shouldBeInstanceOf<LiveServerToolCallCancellation>()
  }

  // ===== LiveServerVoiceActivity & VoiceActivityType Tests =====

  @Test
  fun `LiveServerVoiceActivity with ACTIVITY_START and fractional audioOffset`() {
    val json = """{"voiceActivity": {"type": "ACTIVITY_START", "audioOffset": "2.520s"}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    val voiceActivity = message.toPublic()

    voiceActivity.shouldBeInstanceOf<LiveServerVoiceActivity>()
    voiceActivity.type shouldBe VoiceActivityType.ACTIVITY_START
    voiceActivity.audioOffset.shouldNotBeNull()
    voiceActivity.audioOffset?.inWholeMilliseconds shouldBe 2520
  }

  @Test
  fun `LiveServerVoiceActivity with ACTIVITY_END and fractional audioOffset`() {
    val json = """{"voiceActivity": {"type": "ACTIVITY_END", "audioOffset": "3.640s"}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    val voiceActivity = message.toPublic()

    voiceActivity.shouldBeInstanceOf<LiveServerVoiceActivity>()
    voiceActivity.type shouldBe VoiceActivityType.ACTIVITY_END
    voiceActivity.audioOffset.shouldNotBeNull()
    voiceActivity.audioOffset?.inWholeMilliseconds shouldBe 3640
  }

  @Test
  fun `LiveServerVoiceActivity with TYPE_UNSPECIFIED maps to UNKNOWN`() {
    val json = """{"voiceActivity": {"type": "TYPE_UNSPECIFIED", "audioOffset": "0s"}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    val voiceActivity = message.toPublic()

    voiceActivity.shouldBeInstanceOf<LiveServerVoiceActivity>()
    voiceActivity.type shouldBe VoiceActivityType.UNKNOWN
    voiceActivity.audioOffset.shouldNotBeNull()
    voiceActivity.audioOffset?.inWholeMilliseconds shouldBe 0
  }

  @Test
  fun `LiveServerVoiceActivity with unrecognized type maps to UNKNOWN`() {
    val json = """{"voiceActivity": {"type": "FUTURE_ACTIVITY_TYPE", "audioOffset": "1s"}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    val voiceActivity = message.toPublic()

    voiceActivity.shouldBeInstanceOf<LiveServerVoiceActivity>()
    voiceActivity.type shouldBe VoiceActivityType.UNKNOWN
    voiceActivity.audioOffset?.inWholeSeconds shouldBe 1
  }

  @Test
  fun `LiveServerVoiceActivity with missing fields defaults to UNKNOWN and null audioOffset`() {
    val json = """{"voiceActivity": {}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    val voiceActivity = message.toPublic()

    voiceActivity.shouldBeInstanceOf<LiveServerVoiceActivity>()
    voiceActivity.type shouldBe VoiceActivityType.UNKNOWN
    voiceActivity.audioOffset.shouldBeNull()
  }

  @Test
  fun `LiveServerVoiceActivity with null fields defaults to UNKNOWN and null audioOffset`() {
    val json = """{"voiceActivity": {"type": null, "audioOffset": null}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    val voiceActivity = message.toPublic()

    voiceActivity.shouldBeInstanceOf<LiveServerVoiceActivity>()
    voiceActivity.type shouldBe VoiceActivityType.UNKNOWN
    voiceActivity.audioOffset.shouldBeNull()
  }

  @Test
  fun `LiveServerVoiceActivity with malformed audioOffset returns null audioOffset`() {
    val json = """{"voiceActivity": {"type": "ACTIVITY_START", "audioOffset": "invalid"}}"""

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
    val voiceActivity = message.toPublic()

    voiceActivity.shouldBeInstanceOf<LiveServerVoiceActivity>()
    voiceActivity.type shouldBe VoiceActivityType.ACTIVITY_START
    voiceActivity.audioOffset.shouldBeNull()
  }

  @Test
  fun `LiveServerVoiceActivity with non-finite audioOffset returns null audioOffset`() {
    for (raw in listOf("NaNs", "Infinitys", "-Infinitys")) {
      val json = """{"voiceActivity": {"type": "ACTIVITY_START", "audioOffset": "$raw"}}"""

      val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
      val voiceActivity = message.toPublic()

      voiceActivity.shouldBeInstanceOf<LiveServerVoiceActivity>()
      voiceActivity.type shouldBe VoiceActivityType.ACTIVITY_START
      voiceActivity.audioOffset.shouldBeNull()
    }
  }

  @Test
  fun `LiveServerGoAway with non-finite timeLeft returns null timeLeft`() {
    for (raw in listOf("NaNs", "Infinitys")) {
      val json = """{"goAway": {"timeLeft": "$raw"}}"""

      val message = JSON.decodeFromString<InternalLiveServerMessage>(json)
      val goAway = message.toPublic()

      goAway.shouldBeInstanceOf<LiveServerGoAway>()
      goAway.timeLeft.shouldBeNull()
    }
  }

  @Test
  fun `VoiceActivityType equals hashCode and toString behave as expected`() {
    VoiceActivityType.ACTIVITY_START shouldBe VoiceActivityType.ACTIVITY_START
    VoiceActivityType.ACTIVITY_START shouldNotBe VoiceActivityType.ACTIVITY_END
    VoiceActivityType.ACTIVITY_START shouldNotBe VoiceActivityType.UNKNOWN
    VoiceActivityType.ACTIVITY_START.equals("ACTIVITY_START") shouldBe false
    VoiceActivityType.ACTIVITY_START.equals(null) shouldBe false

    VoiceActivityType.ACTIVITY_START.hashCode() shouldBe "ACTIVITY_START".hashCode()
    VoiceActivityType.ACTIVITY_END.hashCode() shouldBe "ACTIVITY_END".hashCode()
    VoiceActivityType.UNKNOWN.hashCode() shouldBe "TYPE_UNSPECIFIED".hashCode()

    VoiceActivityType.ACTIVITY_START.toString() shouldBe "VoiceActivityType(ACTIVITY_START)"
    VoiceActivityType.ACTIVITY_END.toString() shouldBe "VoiceActivityType(ACTIVITY_END)"
    VoiceActivityType.UNKNOWN.toString() shouldBe "VoiceActivityType(TYPE_UNSPECIFIED)"
  }

  // ===== LiveServerMessage UsageMetadata Deserialization Tests =====

  @Test
  fun `LiveServerContent parses Agent Platform usageMetadata with candidatesTokenCount`() {
    val json =
      """
      {
        "serverContent": {
          "modelTurn": null,
          "interrupted": false,
          "turnComplete": true
        },
        "usageMetadata": {
          "promptTokenCount": 6,
          "candidatesTokenCount": 22,
          "totalTokenCount": 28,
          "thoughtsTokenCount": 4,
          "promptTokensDetails": [
            {"modality": "TEXT", "tokenCount": 6}
          ],
          "candidatesTokensDetails": [
            {"modality": "AUDIO", "tokenCount": 22}
          ]
        }
      }
      """
        .trimIndent()

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json).toPublic()

    message.shouldBeInstanceOf<LiveServerContent>()
    message.turnComplete shouldBe true
    val usage = message.usageMetadata.shouldNotBeNull()
    usage.promptTokenCount shouldBe 6
    usage.candidatesTokenCount shouldBe 22
    usage.totalTokenCount shouldBe 28
    usage.thoughtsTokenCount shouldBe 4
    usage.promptTokensDetails.size shouldBe 1
    usage.promptTokensDetails[0].modality shouldBe ContentModality.TEXT
    usage.promptTokensDetails[0].tokenCount shouldBe 6
    usage.candidatesTokensDetails.size shouldBe 1
    usage.candidatesTokensDetails[0].modality shouldBe ContentModality.AUDIO
    usage.candidatesTokensDetails[0].tokenCount shouldBe 22
  }

  @Test
  fun `LiveServerContent normalizes Gemini Developer API responseTokenCount and responseTokensDetails`() {
    val json =
      """
      {
        "serverContent": {
          "turnComplete": true
        },
        "usageMetadata": {
          "promptTokenCount": 1120,
          "responseTokenCount": 31,
          "totalTokenCount": 1151,
          "thoughtsTokenCount": 29,
          "promptTokensDetails": [
            {"modality": "TEXT", "tokenCount": 1120}
          ],
          "responseTokensDetails": [
            {"modality": "AUDIO", "tokenCount": 31}
          ]
        }
      }
      """
        .trimIndent()

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json).toPublic()

    message.shouldBeInstanceOf<LiveServerContent>()
    val usage = message.usageMetadata.shouldNotBeNull()
    usage.promptTokenCount shouldBe 1120
    usage.candidatesTokenCount shouldBe 31
    usage.totalTokenCount shouldBe 1151
    usage.thoughtsTokenCount shouldBe 29
    usage.candidatesTokensDetails.size shouldBe 1
    usage.candidatesTokensDetails[0].modality shouldBe ContentModality.AUDIO
    usage.candidatesTokensDetails[0].tokenCount shouldBe 31
  }

  @Test
  fun `Standalone usageMetadata frame returns LiveServerUnknownMessage with usageMetadata`() {
    val json =
      """
      {
        "usageMetadata": {
          "promptTokenCount": 120,
          "responseTokenCount": 95,
          "totalTokenCount": 215
        }
      }
      """
        .trimIndent()

    val message = JSON.decodeFromString<InternalLiveServerMessage>(json).toPublic()

    message.shouldBeInstanceOf<LiveServerUnknownMessage>()
    val usage = message.usageMetadata.shouldNotBeNull()
    usage.promptTokenCount shouldBe 120
    usage.candidatesTokenCount shouldBe 95
    usage.totalTokenCount shouldBe 215
  }

  @Test
  fun `LiveServerMessage omits usageMetadata cleanly when absent or null`() {
    val absentJson = """{"serverContent": {"turnComplete": false}}"""
    val nullJson = """{"serverContent": {"turnComplete": true}, "usageMetadata": null}"""

    JSON.decodeFromString<InternalLiveServerMessage>(absentJson)
      .toPublic()
      .usageMetadata
      .shouldBeNull()
    JSON.decodeFromString<InternalLiveServerMessage>(nullJson)
      .toPublic()
      .usageMetadata
      .shouldBeNull()
    LiveServerSetupComplete.usageMetadata.shouldBeNull()
  }

  @Test
  fun `LiveServerVoiceActivity and LiveServerToolCall preserve top-level usageMetadata`() {
    val voiceJson =
      """
      {
        "voiceActivity": {"type": "ACTIVITY_END", "audioOffset": "1.25s"},
        "usageMetadata": {"promptTokenCount": 10, "totalTokenCount": 10}
      }
      """
        .trimIndent()

    val message = JSON.decodeFromString<InternalLiveServerMessage>(voiceJson).toPublic()
    message.shouldBeInstanceOf<LiveServerVoiceActivity>()
    val usage = message.usageMetadata.shouldNotBeNull()
    usage.promptTokenCount shouldBe 10
    usage.totalTokenCount shouldBe 10

    val toolCallJson =
      """
      {
        "toolCall": {
          "functionCalls": [{"name": "getWeather", "args": {}, "id": "call-1"}]
        },
        "usageMetadata": {"promptTokenCount": 14, "responseTokenCount": 8, "totalTokenCount": 22}
      }
      """
        .trimIndent()

    val toolCallMessage = JSON.decodeFromString<InternalLiveServerMessage>(toolCallJson).toPublic()
    toolCallMessage.shouldBeInstanceOf<LiveServerToolCall>()
    val toolUsage = toolCallMessage.usageMetadata.shouldNotBeNull()
    toolUsage.promptTokenCount shouldBe 14
    toolUsage.candidatesTokenCount shouldBe 8
    toolUsage.totalTokenCount shouldBe 22
  }

  @Test
  fun `UsageMetadata handles explicit null vs zero candidatesTokenCount fallback`() {
    val explicitNullJson =
      """
      {
        "serverContent": {"turnComplete": true},
        "usageMetadata": {
          "promptTokenCount": 10,
          "candidatesTokenCount": null,
          "responseTokenCount": 31,
          "candidatesTokensDetails": null,
          "responseTokensDetails": [{"modality": "AUDIO", "tokenCount": 31}],
          "totalTokenCount": 41
        }
      }
      """
        .trimIndent()

    val nullFallback =
      JSON.decodeFromString<InternalLiveServerMessage>(explicitNullJson)
        .toPublic()
        .usageMetadata
        .shouldNotBeNull()
    nullFallback.candidatesTokenCount shouldBe 31
    nullFallback.candidatesTokensDetails.size shouldBe 1
    nullFallback.candidatesTokensDetails[0].modality shouldBe ContentModality.AUDIO

    val explicitZeroJson =
      """
      {
        "serverContent": {"turnComplete": true},
        "usageMetadata": {
          "promptTokenCount": 10,
          "candidatesTokenCount": 0,
          "responseTokenCount": 31,
          "totalTokenCount": 10
        }
      }
      """
        .trimIndent()

    val zeroPreserved =
      JSON.decodeFromString<InternalLiveServerMessage>(explicitZeroJson)
        .toPublic()
        .usageMetadata
        .shouldNotBeNull()
    zeroPreserved.candidatesTokenCount shouldBe 0
  }

  // ===== LiveServerContent InteractionStatus Tests =====

  @Test
  fun `LiveServerContent with INTERACTION_STATUS_UNSPECIFIED maps to UNSPECIFIED`() {
    val json =
      """{"serverContent": {"turnComplete": true, "interactionStatus": "INTERACTION_STATUS_UNSPECIFIED"}}"""

    val content = JSON.decodeFromString<InternalLiveServerMessage>(json).toPublic()
    content.shouldBeInstanceOf<LiveServerContent>()
    content.turnComplete shouldBe true
    content.interactionStatus shouldBe InteractionStatus.UNSPECIFIED
  }

  @Test
  fun `LiveServerContent with IN_PROGRESS maps to IN_PROGRESS`() {
    val json = """{"serverContent": {"turnComplete": true, "interactionStatus": "IN_PROGRESS"}}"""

    val content = JSON.decodeFromString<InternalLiveServerMessage>(json).toPublic()
    content.shouldBeInstanceOf<LiveServerContent>()
    content.turnComplete shouldBe true
    content.interactionStatus shouldBe InteractionStatus.IN_PROGRESS
  }

  @Test
  fun `LiveServerContent with IDLE maps to IDLE`() {
    val json = """{"serverContent": {"turnComplete": true, "interactionStatus": "IDLE"}}"""

    val content = JSON.decodeFromString<InternalLiveServerMessage>(json).toPublic()
    content.shouldBeInstanceOf<LiveServerContent>()
    content.turnComplete shouldBe true
    content.interactionStatus shouldBe InteractionStatus.IDLE
  }

  @Test
  fun `LiveServerContent with deprecated REQUIRES_ACTION maps to UNSPECIFIED`() {
    val json =
      """{"serverContent": {"turnComplete": true, "interactionStatus": "REQUIRES_ACTION"}}"""

    val content = JSON.decodeFromString<InternalLiveServerMessage>(json).toPublic()
    content.shouldBeInstanceOf<LiveServerContent>()
    content.interactionStatus shouldBe InteractionStatus.UNSPECIFIED
  }

  @Test
  fun `LiveServerContent with unknown interactionStatus maps to UNSPECIFIED`() {
    val json =
      """{"serverContent": {"turnComplete": false, "interactionStatus": "FUTURE_STATUS"}}"""

    val content = JSON.decodeFromString<InternalLiveServerMessage>(json).toPublic()
    content.shouldBeInstanceOf<LiveServerContent>()
    content.interactionStatus shouldBe InteractionStatus.UNSPECIFIED
  }

  @Test
  fun `LiveServerContent with null or absent interactionStatus maps to null`() {
    val absentJson = """{"serverContent": {"turnComplete": true}}"""
    val absent = JSON.decodeFromString<InternalLiveServerMessage>(absentJson).toPublic()
    absent.shouldBeInstanceOf<LiveServerContent>()
    absent.interactionStatus.shouldBeNull()

    val nullJson = """{"serverContent": {"turnComplete": true, "interactionStatus": null}}"""
    val explicitNull = JSON.decodeFromString<InternalLiveServerMessage>(nullJson).toPublic()
    explicitNull.shouldBeInstanceOf<LiveServerContent>()
    explicitNull.interactionStatus.shouldBeNull()
  }
}
