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

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Telemetry data recovered from a crashed launch, identified by its [id]. */
@Serializable
internal data class TelemetrySession(val id: TelemetrySessionId, val spans: List<Span>)

/**
 * Validated, folder-safe local storage ID for a Crashlytics Telemetry launch.
 *
 * Formatted as `<12-hex-ms>_<4-hex-seq>_<8-hex-random>` (26 characters), so lexicographical order
 * matches launch creation order. This is a local Telemetry storage ID, distinct from the Firebase
 * Sessions App Quality Session ID and the Crashlytics session ID.
 */
@Serializable(with = TelemetrySessionIdSerializer::class)
internal class TelemetrySessionId
private constructor(
  val value: String,
  val timestampMillis: Long,
) : Comparable<TelemetrySessionId> {
  override fun compareTo(other: TelemetrySessionId): Int = value.compareTo(other.value)

  override fun equals(other: Any?): Boolean = other is TelemetrySessionId && value == other.value

  override fun hashCode(): Int = value.hashCode()

  override fun toString(): String = value

  companion object {
    private const val MAX_TIMESTAMP_MILLIS = 0xFFFF_FFFF_FFFFL
    private val FORMAT = Regex("([0-9a-f]{12})_[0-9a-f]{4}_[0-9a-f]{8}")
    private val nextSequence = AtomicInteger(0)

    fun create(nowMillis: Long): TelemetrySessionId {
      val clampedMillis = nowMillis.coerceIn(0L, MAX_TIMESTAMP_MILLIS)
      val timeHex = clampedMillis.toString(16).padStart(12, '0')
      val seqHex = (nextSequence.incrementAndGet() and 0xFFFF).toString(16).padStart(4, '0')
      val randomBits = (UUID.randomUUID().mostSignificantBits ushr 32) and 0xFFFF_FFFFL
      val randomHex = randomBits.toString(16).padStart(8, '0')
      return TelemetrySessionId("${timeHex}_${seqHex}_${randomHex}", clampedMillis)
    }

    /** Parses [raw] into a validated [TelemetrySessionId], or returns `null` if malformed. */
    fun parse(raw: String): TelemetrySessionId? {
      val match = FORMAT.matchEntire(raw) ?: return null
      return TelemetrySessionId(raw, match.groupValues[1].toLong(16))
    }
  }
}

internal object TelemetrySessionIdSerializer : KSerializer<TelemetrySessionId> {
  override val descriptor: SerialDescriptor =
    PrimitiveSerialDescriptor("TelemetrySessionId", PrimitiveKind.STRING)

  override fun serialize(encoder: Encoder, value: TelemetrySessionId) {
    encoder.encodeString(value.value)
  }

  override fun deserialize(decoder: Decoder): TelemetrySessionId {
    val raw = decoder.decodeString()
    return requireNotNull(TelemetrySessionId.parse(raw)) { "Invalid telemetry session ID: $raw" }
  }
}
