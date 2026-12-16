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
import java.io.File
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
  private val serializer: SessionSerializer = JsonSessionSerializer(),
) {
  private val finalizedSessionsDir = File(storageRoot, FINALIZED_SESSIONS_DIR_NAME)

  /**
   * Takes responsibility for [session], returning `true` once the caller can delete its copy: the
   * session was saved, or it is empty or invalid and not worth keeping. Returns `false` only when
   * writing fails in a way worth retrying on a later launch.
   */
  fun accept(session: TelemetrySession): Boolean {
    if (session.spans.isEmpty()) {
      return true
    }
    val encoded =
      try {
        serializer.encode(session)
      } catch (e: IllegalArgumentException) {
        // kotlinx.serialization.SerializationException extends IllegalArgumentException.
        Log.d(LOG_TAG, "Discarding invalid session ${session.id}", e)
        return true
      }
    return writeAtomically(session.id, encoded)
  }

  /**
   * Deletes leftover entries, invalid filenames, expired sessions, unreadable finalized files, and
   * overflow sessions beyond the newest [MAX_FINALIZED_SESSIONS] valid readable files, returning
   * the retained sessions newest first in a single pass.
   */
  fun pruneAndReadSessions(): List<TelemetrySession> {
    val (saved, leftovers) =
      finalizedSessionsDir.listFiles().orEmpty().partition {
        it.isFile && it.name.endsWith(SPANS_SUFFIX)
      }
    leftovers.forEach { it.deleteRecursively() }

    val oldestAllowed = clockMillis() - MAX_FINALIZED_SESSION_AGE_MILLIS
    val validCandidates = mutableListOf<Pair<TelemetrySessionId, File>>()
    for (file in saved) {
      val id = TelemetrySessionId.parse(file.name.removeSuffix(SPANS_SUFFIX))
      if (id == null || id.timestampMillis < oldestAllowed) {
        file.delete()
      } else {
        validCandidates += id to file
      }
    }
    validCandidates.sortByDescending { it.first }

    val keptSessions = mutableListOf<TelemetrySession>()
    for ((id, file) in validCandidates) {
      if (keptSessions.size >= MAX_FINALIZED_SESSIONS) {
        file.delete()
        continue
      }
      val session = readMatchingSession(file, id)
      if (session != null) {
        keptSessions += session
      } else {
        file.delete()
      }
    }
    return keptSessions
  }

  /** Deletes the finalized snapshot file for [sessionId]. */
  fun delete(sessionId: TelemetrySessionId) {
    sessionFile(sessionId).delete()
  }

  private fun sessionFile(sessionId: TelemetrySessionId): File =
    File(finalizedSessionsDir, "${sessionId.value}$SPANS_SUFFIX")

  /**
   * Writes [bytes] to a synced temporary file and renames it over the session file, so a process
   * death partway through never leaves a partial `.spans` file for [pruneAndReadSessions] to read.
   */
  private fun writeAtomically(sessionId: TelemetrySessionId, bytes: ByteArray): Boolean {
    val temp = File(finalizedSessionsDir, "${sessionId.value}$TEMP_SUFFIX")
    val saved =
      try {
        finalizedSessionsDir.mkdirs()
        FileOutputStream(temp).use { file ->
          file.write(bytes)
          file.fd.sync()
        }
        // Rename atomically replaces any existing file, including a corrupt one.
        temp.renameTo(sessionFile(sessionId))
      } catch (e: IOException) {
        Log.d(LOG_TAG, "Could not save finalized session $sessionId", e)
        false
      }
    if (!saved) {
      temp.delete()
    }
    return saved
  }

  private fun readMatchingSession(file: File, expectedId: TelemetrySessionId): TelemetrySession? {
    return try {
      serializer.decode(file.readBytes()).takeIf { it.id == expectedId }
    } catch (e: IOException) {
      // Also covers CharacterCodingException from invalid UTF-8 in the serializer.
      Log.d(LOG_TAG, "Unreadable finalized session $expectedId", e)
      null
    } catch (e: IllegalArgumentException) {
      // Covers bounds checks and kotlinx.serialization's SerializationException.
      Log.d(LOG_TAG, "Unreadable finalized session $expectedId", e)
      null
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
