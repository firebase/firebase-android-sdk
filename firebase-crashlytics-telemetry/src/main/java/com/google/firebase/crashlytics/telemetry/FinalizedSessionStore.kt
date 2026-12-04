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
   * Saves [session] and returns whether a readable finalized file is safely on disk.
   *
   * Returns `true` right away if `<telemetrySessionId>.spans` already exists and is readable, such
   * as when a prior launch died after saving the file and before deleting the folder in
   * [OpenSessionStore]. Otherwise the store writes to a temporary file, calls `sync`, and renames
   * it so a process death partway through never leaves a partial `.spans` file that [readSessions]
   * would read.
   */
  fun save(session: TelemetrySession): Boolean {
    if (session.spans.isEmpty()) return false
    val target = sessionFile(session.id)
    if (target.isFile && isReadable(target, session.id)) return true

    val temp = File(finalizedSessionsDir, "${session.id.value}$TEMP_SUFFIX")
    try {
      finalizedSessionsDir.mkdirs()
      if (target.isDirectory) {
        target.deleteRecursively()
      }
      val encoded = serializer.encode(session.spans)
      FileOutputStream(temp).use { file ->
        file.write(encoded)
        file.fd.sync()
      }
      if (temp.renameTo(target)) return true
    } catch (e: Exception) {
      Log.d(LOG_TAG, "Could not save finalized session ${session.id}", e)
    }
    temp.delete()
    return false
  }

  /**
   * Deletes leftover entries, invalid filenames, expired sessions, unreadable finalized files, and
   * overflow sessions beyond the newest [MAX_FINALIZED_SESSIONS] valid readable files.
   */
  fun prune() {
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

    var keptCount = 0
    for ((id, file) in validCandidates) {
      if (keptCount >= MAX_FINALIZED_SESSIONS) {
        file.delete()
        continue
      }
      if (isReadable(file, id)) {
        keptCount++
      } else {
        file.delete()
      }
    }
  }

  /**
   * Reads all readable finalized sessions newest first without modifying disk state.
   *
   * Call [prune] beforehand to remove leftover, expired, overflow, and unreadable files.
   */
  fun readSessions(): List<TelemetrySession> =
    finalizedSessionsDir
      .listFiles { file -> file.isFile && file.name.endsWith(SPANS_SUFFIX) }
      .orEmpty()
      .mapNotNull { file ->
        TelemetrySessionId.parse(file.name.removeSuffix(SPANS_SUFFIX))?.let { it to file }
      }
      .sortedByDescending { it.first }
      .mapNotNull { (id, file) ->
        try {
          TelemetrySession(id, serializer.decode(file.readBytes()))
        } catch (e: Exception) {
          Log.d(LOG_TAG, "Skipping unreadable finalized session $id", e)
          null
        }
      }

  /** Deletes the finalized snapshot file for [sessionId]. */
  fun delete(sessionId: TelemetrySessionId) {
    sessionFile(sessionId).delete()
  }

  private fun sessionFile(sessionId: TelemetrySessionId): File =
    File(finalizedSessionsDir, "${sessionId.value}$SPANS_SUFFIX")

  private fun isReadable(file: File, sessionId: TelemetrySessionId): Boolean =
    try {
      serializer.decode(file.readBytes())
      true
    } catch (e: Exception) {
      Log.d(LOG_TAG, "Unreadable finalized session $sessionId", e)
      false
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
