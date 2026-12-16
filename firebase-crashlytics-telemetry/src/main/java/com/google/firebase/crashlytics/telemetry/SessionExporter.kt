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
import io.opentelemetry.sdk.trace.export.SpanExporter
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Uploads a finalized [TelemetrySession] snapshot to a remote telemetry backend. */
internal fun interface SessionExporter {
  /** Returns `true` if [session] was exported and may be deleted from local storage. */
  suspend fun export(session: TelemetrySession): Boolean
}

/** Adapts OpenTelemetry's [SpanExporter] to export crash [TelemetrySession] snapshots. */
internal class OtlpSessionExporter(private val spanExporter: SpanExporter) : SessionExporter {
  override suspend fun export(session: TelemetrySession): Boolean {
    if (session.spans.isEmpty()) {
      return true
    }
    Log.d(
      LOG_TAG,
      "Exporting ${session.spans.size} spans from finalized session ${session.id}.",
    )
    val result =
      try {
        spanExporter.export(session.spans.map { it.toSpanData() })
      } catch (e: Exception) {
        Log.d(LOG_TAG, "Failed to export finalized session ${session.id}", e)
        return false
      }
    return suspendCancellableCoroutine { continuation ->
      result.whenComplete {
        if (continuation.isActive) {
          continuation.resume(result.isSuccess)
        }
      }
    }
  }

  private companion object {
    const val LOG_TAG = "OtlpSessionExporter"
  }
}
