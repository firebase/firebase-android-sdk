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

import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Keeps immutable pre-upload crash snapshots under `finalized-sessions/` until Telemetry uploads
 * them.
 *
 * Each file reuses the session's [TelemetrySessionId] (`<telemetrySessionId>.spans`), so saving the
 * same session twice is idempotent and its age tracks when the crashed launch started. The store
 * keeps at most [MAX_FINALIZED_SESSIONS] sessions, and none older than
 * [MAX_FINALIZED_SESSION_AGE_MILLIS].
 */
internal class FinalizedSessionStore(
  storageRoot: File,
  private val clockMillis: () -> Long = System::currentTimeMillis,
) {
  private val finalizedSessionsDir = File(storageRoot, FINALIZED_SESSIONS_DIR_NAME)

  /**
   * Saves [session] and returns whether the finalized file is safely on disk.
   *
   * Returns `true` right away if `<telemetrySessionId>.spans` already exists, such as when a prior
   * launch died after saving the file and before deleting the folder in [OpenSessionStore].
   * Otherwise the store writes to a temporary file, calls `sync`, and renames it so a process death
   * partway through never leaves a partial `.spans` file that [loadSessions] would read.
   */
  fun save(session: TelemetrySession): Boolean {
    val telemetrySessionId = session.telemetrySessionId
    val target = File(finalizedSessionsDir, "$telemetrySessionId$SPANS_SUFFIX")
    if (target.exists()) return true

    val temp = File(finalizedSessionsDir, "$telemetrySessionId$TEMP_SUFFIX")
    try {
      finalizedSessionsDir.mkdirs()
      FileOutputStream(temp).use { file ->
        DataOutputStream(BufferedOutputStream(file)).run {
          writeInt(session.spans.size)
          for (span in session.spans) {
            writeUTF(span.traceId)
            writeUTF(span.spanId)
            writeUTF(span.parentSpanId)
            writeLong(span.startTime)
            writeUTF(span.name)
            writeInt(span.attributes.size)
            for ((key, value) in span.attributes) {
              writeUTF(key)
              writeUTF(value)
            }
          }
          flush()
        }
        file.fd.sync()
      }
      if (temp.renameTo(target)) return true
    } catch (e: IOException) {
      Log.d(LOG_TAG, "Could not save finalized session $telemetrySessionId", e)
    }
    temp.delete()
    return false
  }

  /**
   * Deletes finalized sessions that are past the limits or unreadable, and returns the rest, newest
   * first.
   *
   * [TelemetrySessionId.create] puts the fixed-width hex timestamp first, so sorting by name sorts
   * by creation time.
   */
  fun loadSessions(): List<TelemetrySession> {
    val (saved, leftovers) =
      finalizedSessionsDir.listFiles().orEmpty().partition {
        it.isFile && it.name.endsWith(SPANS_SUFFIX)
      }
    leftovers.forEach { it.delete() }

    val oldestAllowed = clockMillis() - MAX_FINALIZED_SESSION_AGE_MILLIS
    val newestFirst = saved.sortedByDescending { it.name }
    val kept =
      newestFirst.take(MAX_FINALIZED_SESSIONS).filter { file ->
        val telemetrySessionId = file.name.removeSuffix(SPANS_SUFFIX)
        TelemetrySessionId.timestampMillis(telemetrySessionId)?.let { it >= oldestAllowed } == true
      }
    newestFirst.filterNot { it in kept }.forEach { it.delete() }

    return kept.mapNotNull { file ->
      val telemetrySessionId = file.name.removeSuffix(SPANS_SUFFIX)
      try {
        TelemetrySession(telemetrySessionId, readSpans(file))
      } catch (e: Exception) {
        Log.d(LOG_TAG, "Deleting unreadable finalized session $telemetrySessionId", e)
        file.delete()
        null
      }
    }
  }

  /** Deletes the finalized file for [telemetrySessionId] once Telemetry has uploaded it. */
  fun delete(telemetrySessionId: String) {
    File(finalizedSessionsDir, "$telemetrySessionId$SPANS_SUFFIX").delete()
  }

  private fun readSpans(file: File): List<Span> =
    DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
      val spanCount = input.readInt()
      require(spanCount in 0..MmapSize.LARGE.config.maxSpans) { "Invalid span count: $spanCount" }
      List(spanCount) {
        Span(
          traceId = input.readUTF(),
          spanId = input.readUTF(),
          parentSpanId = input.readUTF(),
          startTime = input.readLong(),
          name = input.readUTF(),
          attributes =
            buildMap {
              val attributeCount = input.readInt()
              require(attributeCount in 0..MmapSize.LARGE.config.maxAttributes) {
                "Invalid attribute count: $attributeCount"
              }
              repeat(attributeCount) { put(input.readUTF(), input.readUTF()) }
            },
        )
      }
    }

  private companion object {
    const val LOG_TAG = "FinalizedSessionStore"
    const val FINALIZED_SESSIONS_DIR_NAME = "finalized-sessions"
    const val SPANS_SUFFIX = ".spans"
    const val TEMP_SUFFIX = ".tmp"
    const val MAX_FINALIZED_SESSIONS = 4
    val MAX_FINALIZED_SESSION_AGE_MILLIS = TimeUnit.DAYS.toMillis(14)
  }
}
