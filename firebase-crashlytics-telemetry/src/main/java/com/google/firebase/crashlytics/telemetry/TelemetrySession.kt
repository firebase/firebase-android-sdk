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

/** Telemetry data recovered from a crashed launch, identified by its [telemetrySessionId]. */
internal data class TelemetrySession(val telemetrySessionId: String, val spans: List<Span>)

/**
 * Generates and parses folder-safe local storage IDs for Crashlytics Telemetry launches.
 *
 * Each ID is formatted as `<12-hex-ms>_<4-hex-seq>_<8-hex-pid>_<uuid>`, so sorting
 * lexicographically sorts by launch creation time. This is a local Telemetry storage ID, distinct
 * from the Firebase Sessions App Quality Session ID and the Crashlytics session ID.
 */
internal object TelemetrySessionId {
  private const val MAX_TIMESTAMP_MILLIS = 0xFFFF_FFFF_FFFFL
  private val nextSequence = AtomicInteger(0)

  fun create(nowMillis: Long, pid: Int): String {
    val timeHex =
      (nowMillis.coerceAtLeast(0L) and MAX_TIMESTAMP_MILLIS).toString(16).padStart(12, '0')
    val seqHex = (nextSequence.incrementAndGet() and 0xFFFF).toString(16).padStart(4, '0')
    val pidHex = (pid.toLong() and 0xFFFF_FFFFL).toString(16).padStart(8, '0')
    return "${timeHex}_${seqHex}_${pidHex}_${UUID.randomUUID()}"
  }

  /**
   * Returns the creation time encoded at the start of [telemetrySessionId], or `null` if invalid.
   */
  fun timestampMillis(telemetrySessionId: String): Long? =
    telemetrySessionId
      .substringBefore('_', missingDelimiterValue = "")
      .takeIf { it.length == 12 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
      ?.toLongOrNull(16)
}
