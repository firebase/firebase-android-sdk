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

package com.google.firebase.crashlytics.telemetry

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Serializes and validates crash [Span] lists stored by [FinalizedSessionStore]. */
internal interface SessionSerializer {
  fun encode(spans: List<Span>): ByteArray

  fun decode(bytes: ByteArray): List<Span>
}

/**
 * JSON-backed [SessionSerializer] using `kotlinx.serialization`.
 *
 * Ignores unknown fields so newer snapshot schemas remain readable across versions, and validates
 * span and attribute bounds on both write and read.
 */
internal class JsonSessionSerializer(
  private val maxSpans: Int = MmapSize.LARGE.config.maxSpans,
  private val maxAttributes: Int = MmapSize.LARGE.config.maxAttributes,
) : SessionSerializer {
  override fun encode(spans: List<Span>): ByteArray {
    validate(spans)
    return json
      .encodeToString(SerializedSession.serializer(), SerializedSession(spans))
      .encodeToByteArray()
  }

  override fun decode(bytes: ByteArray): List<Span> {
    require(bytes.isNotEmpty()) { "Empty finalized session payload" }
    val payload =
      json.decodeFromString(
        SerializedSession.serializer(),
        bytes.decodeToString(throwOnInvalidSequence = true),
      )
    return payload.spans.also(::validate)
  }

  private fun validate(spans: List<Span>) {
    require(spans.size in 1..maxSpans) { "Invalid span count: ${spans.size}" }
    for (span in spans) {
      require(span.attributes.size <= maxAttributes) {
        "Invalid attribute count: ${span.attributes.size}"
      }
    }
  }

  @Serializable private data class SerializedSession(val spans: List<Span>)

  private companion object {
    val json = Json { ignoreUnknownKeys = true }
  }
}
