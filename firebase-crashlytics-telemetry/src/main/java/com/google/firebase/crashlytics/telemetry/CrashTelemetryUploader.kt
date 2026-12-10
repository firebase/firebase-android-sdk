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

/**
 * Coordinates startup crash-telemetry recovery and upload across [OpenSessionStore],
 * [FinalizedSessionStore], and [SessionExporter].
 */
internal class CrashTelemetryUploader(
  private val openSessionStore: OpenSessionStore,
  private val finalizedSessionStore: FinalizedSessionStore,
  private val sessionExporter: SessionExporter,
  private val isCollectionEnabled: () -> Boolean,
) {
  /**
   * Moves crash-marked open sessions into finalized storage and uploads pending finalized sessions
   * newest first.
   */
  suspend fun uploadPendingSessions() {
    finalizeCrashedSessions()
    exportFinalizedSessions()
  }

  private fun finalizeCrashedSessions() {
    openSessionStore.prune()
    for (session in openSessionStore.readCrashedSessions()) {
      if (session.spans.isEmpty() || finalizedSessionStore.save(session)) {
        openSessionStore.delete(session.id)
      }
    }
  }

  private suspend fun exportFinalizedSessions() {
    val sessions = finalizedSessionStore.pruneAndReadSessions()
    // TODO: Consider purging finalized snapshots at rest when collection is disabled.
    if (!isCollectionEnabled()) {
      return
    }
    for (session in sessions) {
      if (sessionExporter.export(session)) {
        finalizedSessionStore.delete(session.id)
      }
    }
  }
}
