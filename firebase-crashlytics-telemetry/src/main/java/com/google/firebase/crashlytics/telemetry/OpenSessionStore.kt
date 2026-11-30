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
import androidx.annotation.VisibleForTesting
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Manages live per-launch telemetry folders under `open-sessions/<telemetrySessionId>/`.
 *
 * Each launch writes spans to its own `spans.mmap` file. On the next launch, Telemetry calls
 * [markPreviousSessionCrashed] before [openCurrentSession] when Crashlytics reports a crash, then
 * runs [prune], [readCrashedSessions], and [delete] through [CrashTelemetryUploader]. The store
 * keeps at most [MAX_CRASHED_SESSIONS] crashed folders, and none older than
 * [MAX_CRASHED_SESSION_AGE_MILLIS].
 */
internal class OpenSessionStore(
  storageRoot: File,
  private val openSession: (filePath: String) -> MutationContext,
  private val clockMillis: () -> Long = System::currentTimeMillis,
  @get:VisibleForTesting
  val currentSessionId: TelemetrySessionId = TelemetrySessionId.create(clockMillis()),
  private val recoverSpans: (filePath: String) -> List<Span> = { filePath ->
    PersistenceContext.recoverSpans(filePath)
  },
) {
  private val openSessionsDir = File(storageRoot, OPEN_SESSIONS_DIR_NAME)
  private val currentDir = File(openSessionsDir, currentSessionId.value)
  private val latestSessionFile = File(openSessionsDir, LATEST_SESSION_FILE_NAME)

  @Volatile private var previousSessionId: TelemetrySessionId? = null

  /**
   * Creates the current launch's folder, opens its `spans.mmap` file via [openSession], and
   * atomically records [currentSessionId] as the latest launch so the next launch can mark it even
   * if the wall clock moves backward or forward.
   */
  fun openCurrentSession(): MutationContext {
    previousSessionId = readLatestSessionId()
    currentDir.mkdirs()
    val mutationContext = openSession(currentSpanFile().absolutePath)
    writeLatestSessionId(currentSessionId)
    return mutationContext
  }

  /** Returns the `spans.mmap` path for the current launch without modifying disk state. */
  @VisibleForTesting internal fun currentSpanFile(): File = File(currentDir, SPAN_FILE_NAME)

  /**
   * Marks the previous launch's folder as crashed so [prune] retains it and [readCrashedSessions]
   * recovers it across retries until [delete] removes it. Safe to call before [openCurrentSession].
   */
  fun markPreviousSessionCrashed() {
    val previousLaunch = resolvePreviousSessionDir() ?: return
    try {
      File(previousLaunch, CRASHED_MARKER_FILE_NAME).createNewFile()
    } catch (e: IOException) {
      Log.d(LOG_TAG, "Could not mark session ${previousLaunch.name} as crashed", e)
    }
  }

  /**
   * Deletes unmarked, expired, overflow, and stray entries inside `open-sessions/`.
   *
   * Keeps at most [MAX_CRASHED_SESSIONS] crash-marked folders newer than
   * [MAX_CRASHED_SESSION_AGE_MILLIS], and never deletes [currentSessionId] or `latest-session`.
   */
  fun prune() {
    val entries = openSessionsDir.listFiles().orEmpty()
    val validEarlierDirs = mutableListOf<Pair<TelemetrySessionId, File>>()
    for (entry in entries) {
      if (
        (entry.isDirectory && entry.name == currentSessionId.value) ||
          (entry.isFile && entry.name == LATEST_SESSION_FILE_NAME)
      ) {
        continue
      }
      val parsedId = if (entry.isDirectory) TelemetrySessionId.parse(entry.name) else null
      if (parsedId == null) {
        entry.deleteRecursively()
      } else {
        validEarlierDirs += parsedId to entry
      }
    }

    val oldestAllowed = clockMillis() - MAX_CRASHED_SESSION_AGE_MILLIS
    val keptDirs =
      validEarlierDirs
        .sortedBy { it.first }
        .filter { (id, dir) ->
          File(dir, CRASHED_MARKER_FILE_NAME).exists() && id.timestampMillis >= oldestAllowed
        }
        .takeLast(MAX_CRASHED_SESSIONS)
        .mapTo(mutableSetOf()) { it.second }

    for ((_, dir) in validEarlierDirs) {
      if (dir !in keptDirs) {
        dir.deleteRecursively()
      }
    }
  }

  /**
   * Reads all remaining crash-marked earlier session folders, oldest first, without modifying disk
   * state.
   */
  fun readCrashedSessions(): List<TelemetrySession> =
    earlierSessionDirs()
      .filter { (_, dir) -> File(dir, CRASHED_MARKER_FILE_NAME).exists() }
      .map { (id, dir) ->
        TelemetrySession(id, recoverSpans(File(dir, SPAN_FILE_NAME).absolutePath))
      }

  /** Deletes the open session folder for [sessionId], ignoring the current launch. */
  fun delete(sessionId: TelemetrySessionId) {
    if (sessionId == currentSessionId) return
    File(openSessionsDir, sessionId.value).deleteRecursively()
  }

  private fun resolvePreviousSessionDir(): File? {
    val pointerId = previousSessionId ?: readLatestSessionId()
    if (pointerId != null && pointerId != currentSessionId) {
      val pointerDir = File(openSessionsDir, pointerId.value)
      if (pointerDir.isDirectory) return pointerDir
    }
    // Fallback if latest-session is missing or corrupt: pick the newest unmarked earlier folder so
    // an already-marked crash cannot shadow a newer unmarked crash.
    return earlierSessionDirs()
      .lastOrNull { (_, dir) -> !File(dir, CRASHED_MARKER_FILE_NAME).exists() }
      ?.second
  }

  private fun readLatestSessionId(): TelemetrySessionId? {
    if (!latestSessionFile.isFile) return null
    return try {
      TelemetrySessionId.parse(latestSessionFile.readText(Charsets.UTF_8).trim())
    } catch (e: IOException) {
      Log.d(LOG_TAG, "Could not read $LATEST_SESSION_FILE_NAME", e)
      null
    }
  }

  private fun writeLatestSessionId(sessionId: TelemetrySessionId) {
    val temp = File(openSessionsDir, LATEST_SESSION_TEMP_FILE_NAME)
    try {
      openSessionsDir.mkdirs()
      if (latestSessionFile.isDirectory) {
        latestSessionFile.deleteRecursively()
      }
      // Skip fsync on the startup thread; write + rename is atomic in the kernel page cache for
      // app crashes without stalling cold start on flash flush.
      FileOutputStream(temp).use { file -> file.write(sessionId.value.toByteArray(Charsets.UTF_8)) }
      if (!temp.renameTo(latestSessionFile)) {
        temp.delete()
      }
    } catch (e: IOException) {
      Log.d(LOG_TAG, "Could not write $LATEST_SESSION_FILE_NAME", e)
      temp.delete()
    }
  }

  /** Returns valid earlier session folders, oldest first. */
  private fun earlierSessionDirs(): List<Pair<TelemetrySessionId, File>> =
    openSessionsDir
      .listFiles { file -> file.isDirectory && file.name != currentSessionId.value }
      .orEmpty()
      .mapNotNull { dir -> TelemetrySessionId.parse(dir.name)?.let { it to dir } }
      .sortedBy { it.first }

  private companion object {
    const val LOG_TAG = "OpenSessionStore"
    const val OPEN_SESSIONS_DIR_NAME = "open-sessions"
    const val SPAN_FILE_NAME = "spans.mmap"
    const val CRASHED_MARKER_FILE_NAME = "crashed"
    const val LATEST_SESSION_FILE_NAME = "latest-session"
    const val LATEST_SESSION_TEMP_FILE_NAME = "latest-session.tmp"
    const val MAX_CRASHED_SESSIONS = 4
    val MAX_CRASHED_SESSION_AGE_MILLIS = TimeUnit.DAYS.toMillis(7)
  }
}
