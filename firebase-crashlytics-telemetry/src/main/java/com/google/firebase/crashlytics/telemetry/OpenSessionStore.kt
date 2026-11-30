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

import android.os.Process
import android.util.Log
import androidx.annotation.VisibleForTesting
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Manages live per-launch telemetry folders under `open-sessions/<telemetrySessionId>/`.
 *
 * Each launch writes spans to its own `spans.mmap` file. On the next launch, Telemetry calls
 * [markPreviousSessionCrashed] before [openCurrentSession] when Crashlytics reports a crash, then
 * calls [recoverCrashedSessions] to prune unmarked folders and read crash-marked folders so
 * [FinalizedSessionStore] can save them before [delete] removes each open folder. The store keeps
 * at most [MAX_CRASHED_SESSIONS] crashed folders, and none older than
 * [MAX_CRASHED_SESSION_AGE_MILLIS].
 */
internal class OpenSessionStore(
  storageRoot: File,
  private val mmapSize: MmapSize,
  private val clockMillis: () -> Long = System::currentTimeMillis,
  @get:VisibleForTesting
  val currentTelemetrySessionId: String = TelemetrySessionId.create(clockMillis(), Process.myPid()),
  private val openSession: (filePath: String, mmapSize: MmapSize) -> MutationContext =
    PersistenceContext::initialize,
  private val recoverSpans: (filePath: String) -> List<Span> = PersistenceContext::recoverSpans,
) {
  private val openSessionsDir = File(storageRoot, OPEN_SESSIONS_DIR_NAME)

  /** Creates the current launch's folder and opens its `spans.mmap` file for writing. */
  fun openCurrentSession(): MutationContext {
    val dir = File(openSessionsDir, currentTelemetrySessionId).apply { mkdirs() }
    return openSession(File(dir, SPAN_FILE_NAME).absolutePath, mmapSize)
  }

  /**
   * Marks the previous launch's folder as crashed so [recoverCrashedSessions] retains and recovers
   * it across retries until [FinalizedSessionStore] saves it. Safe to call before
   * [openCurrentSession].
   */
  fun markPreviousSessionCrashed() {
    val previousLaunch = earlierSessionDirs().lastOrNull() ?: return
    try {
      File(previousLaunch, CRASHED_MARKER_FILE_NAME).createNewFile()
    } catch (e: IOException) {
      Log.d(LOG_TAG, "Could not mark session ${previousLaunch.name} as crashed", e)
    }
  }

  /**
   * Prunes unmarked, expired, and overflow folders, then recovers and returns every remaining
   * crash-marked session.
   *
   * Each returned folder stays on disk until [delete] is called once [FinalizedSessionStore] has
   * saved it.
   */
  fun recoverCrashedSessions(): List<TelemetrySession> {
    val earlier = earlierSessionDirs()
    val oldestAllowed = clockMillis() - MAX_CRASHED_SESSION_AGE_MILLIS
    val crashedDirs =
      earlier
        .filter { dir ->
          File(dir, CRASHED_MARKER_FILE_NAME).exists() &&
            TelemetrySessionId.timestampMillis(dir.name)?.let { it >= oldestAllowed } == true
        }
        .takeLast(MAX_CRASHED_SESSIONS)
    earlier.filterNot { it in crashedDirs }.forEach { it.deleteRecursively() }

    return crashedDirs.mapNotNull { dir ->
      val spans = recoverSpans(File(dir, SPAN_FILE_NAME).absolutePath)
      if (spans.isEmpty()) {
        dir.deleteRecursively()
        null
      } else {
        TelemetrySession(dir.name, spans)
      }
    }
  }

  /** Deletes an earlier session's folder once [FinalizedSessionStore] has saved it. */
  fun delete(telemetrySessionId: String) {
    File(openSessionsDir, telemetrySessionId).deleteRecursively()
  }

  /**
   * Returns earlier session folders, oldest first. [TelemetrySessionId.create] puts the fixed-width
   * hex timestamp first, so sorting by name sorts by creation time.
   */
  private fun earlierSessionDirs(): List<File> =
    openSessionsDir
      .listFiles { file -> file.isDirectory && file.name != currentTelemetrySessionId }
      .orEmpty()
      .sortedBy { it.name }

  private companion object {
    const val LOG_TAG = "OpenSessionStore"
    const val OPEN_SESSIONS_DIR_NAME = "open-sessions"
    const val SPAN_FILE_NAME = "spans.mmap"
    const val CRASHED_MARKER_FILE_NAME = "crashed"
    const val MAX_CRASHED_SESSIONS = 4
    val MAX_CRASHED_SESSION_AGE_MILLIS = TimeUnit.DAYS.toMillis(7)
  }
}
