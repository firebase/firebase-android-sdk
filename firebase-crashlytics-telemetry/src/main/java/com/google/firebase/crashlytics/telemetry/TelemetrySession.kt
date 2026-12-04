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

/** Telemetry data recovered from a crashed launch, identified by its [id]. */
internal data class TelemetrySession(val id: TelemetrySessionId, val spans: List<Span>)

/**
 * Validated, folder-safe local storage ID for a Crashlytics Telemetry launch.
 *
 * Formatted as `<12-hex-ms>_<4-hex-seq>_<8-hex-random>` (26 characters), so lexicographical order
 * matches launch creation order. This is a local Telemetry storage ID, distinct from the Firebase
 * Sessions App Quality Session ID and the Crashlytics session ID.
 */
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
    private const val EXPECTED_LENGTH = 26
    private const val FIRST_SEPARATOR_INDEX = 12
    private const val SECOND_SEPARATOR_INDEX = 17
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
      if (
        raw.length != EXPECTED_LENGTH ||
          raw[FIRST_SEPARATOR_INDEX] != '_' ||
          raw[SECOND_SEPARATOR_INDEX] != '_'
      ) {
        return null
      }
      for (index in raw.indices) {
        if (index == FIRST_SEPARATOR_INDEX || index == SECOND_SEPARATOR_INDEX) continue
        val ch = raw[index]
        if (ch !in '0'..'9' && ch !in 'a'..'f') return null
      }
      val timestampMillis = raw.substring(0, FIRST_SEPARATOR_INDEX).toLongOrNull(16) ?: return null
      return TelemetrySessionId(raw, timestampMillis)
    }
  }
}
