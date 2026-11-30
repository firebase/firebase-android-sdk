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

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.logs.SdkLoggerProvider
import io.opentelemetry.sdk.logs.export.BatchLogRecordProcessor
import io.opentelemetry.sdk.resources.Resource
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val BASE_ENDPOINT = "https://firebasetelemetry.googleapis.com"
private const val STORAGE_DIR_NAME = ".crashlytics.telemetry.v1"
private const val MAX_UNHASHED_PROCESS_NAME_LENGTH = 40
private val UNSAFE_FILENAME_CHAR_REGEX = Regex("[^a-zA-Z0-9.]")

internal object OpenTelemetryManager {
  // Called eagerly on startup to initialize persistence and upload previous crashes ASAP.
  fun create(
    firebaseCrashlytics: FirebaseCrashlytics?,
    backgroundDispatcher: CoroutineDispatcher,
    blockingDispatcher: CoroutineDispatcher,
  ): OpenTelemetry {
    val firebaseApp = getFirebaseApp()

    val options = firebaseApp.options
    val projectId =
      requireNotNull(options.projectId) {
        "FirebaseOptions.projectId is required to initialize Crashlytics Telemetry"
      }
    val googleAppId = options.applicationId
    val apiKey = options.apiKey
    val context = firebaseApp.applicationContext
    val storageRoot = telemetryStorageRootDir(context.noBackupFilesDir, resolveProcessName(context))

    val resource = Resource.create(Attributes.of(stringKey("gcp.project_id"), projectId))

    val spanExporter = createSpanExporter(projectId, googleAppId, apiKey)
    val logExporter = createLogExporter(projectId, googleAppId, apiKey)

    val backgroundScope =
      CoroutineScope(
        SupervisorJob() +
          backgroundDispatcher +
          CoroutineExceptionHandler { _, throwable ->
            Log.w("OpenTelemetryManager", "Telemetry background task failed.", throwable)
          }
      )
    val openSessionStore = OpenSessionStore(storageRoot, MmapSize.SMALL)
    val finalizedSessionStore = FinalizedSessionStore(storageRoot)
    if (firebaseCrashlytics?.didCrashOnPreviousExecution() == true) {
      // Mark the previous launch's folder before opening the new session so a crash during
      // startup cannot cause the next launch to prune it as unmarked.
      openSessionStore.markPreviousSessionCrashed()
    }
    val mutationContext = openSessionStore.openCurrentSession()

    backgroundScope.launch {
      // Prune unmarked folders and finalize every crashed session on disk before deleting its open
      // folder.
      for (session in openSessionStore.recoverCrashedSessions()) {
        if (finalizedSessionStore.save(session)) {
          openSessionStore.delete(session.telemetrySessionId)
        }
      }

      for (session in finalizedSessionStore.loadSessions()) {
        Log.d(
          "OpenTelemetryManager",
          "Exporting ${session.spans.size} spans from finalized session ${session.telemetrySessionId}.",
        )
        // Run export on Firebase's @Blocking dispatcher to respect @Background StrictMode network
        // checks.
        val result =
          withContext(blockingDispatcher) {
            spanExporter.export(session.spans.map { it.toSpanData() })
          }
        // Delete the finalized file only once the upload succeeds. Otherwise the next launch
        // retries.
        result.whenComplete {
          if (result.isSuccess) {
            backgroundScope.launch { finalizedSessionStore.delete(session.telemetrySessionId) }
          }
        }
      }
    }

    val crashlyticsSpanProcessor = CrashlyticsSpanProcessor(mutationContext, backgroundDispatcher)

    val sdk = createOpenTelemetrySdk(resource, spanExporter, logExporter, crashlyticsSpanProcessor)

    // This wraps it around the Crashlytics delegate.
    // TODO: Document how this won't be necessary after the SpanProcessor interface
    // supports onAttribute.
    return CrashlyticsOpenTelemetryDelegate(sdk, crashlyticsSpanProcessor)
  }

  private fun createOpenTelemetrySdk(
    resource: Resource,
    spanExporter: OtlpHttpSpanExporter,
    logExporter: OtlpHttpLogRecordExporter,
    crashlyticsSpanProcessor: CrashlyticsSpanProcessor,
  ): OpenTelemetrySdk {
    val tracerProvider =
      SdkTracerProvider.builder()
        .setResource(resource)
        .addSpanProcessor(crashlyticsSpanProcessor)
        .addSpanProcessor(BatchSpanProcessor.builder(spanExporter).build())
        .build()

    val loggerProvider =
      SdkLoggerProvider.builder()
        .setResource(resource)
        .addLogRecordProcessor(CrashlyticsLogRecordProcessor())
        .addLogRecordProcessor(BatchLogRecordProcessor.builder(logExporter).build())
        .build()

    return OpenTelemetrySdk.builder()
      .setTracerProvider(tracerProvider)
      .setLoggerProvider(loggerProvider)
      .build()
  }

  private fun getFirebaseApp(): FirebaseApp {
    return try {
      FirebaseApp.getInstance()
    } catch (e: IllegalStateException) {
      throw IllegalStateException(
        "Please add a google-service.json file to the app to configure logs",
        e,
      )
    }
  }

  private fun createSpanExporter(
    projectId: String,
    googleAppId: String,
    apiKey: String,
  ): OtlpHttpSpanExporter {
    val tracesEndpoint =
      "$BASE_ENDPOINT/v1/projects/$projectId/apps/$googleAppId/locations/global/traces"
    return OtlpHttpSpanExporter.builder()
      .setEndpoint(tracesEndpoint)
      .addHeader("X-Goog-Api-Key", apiKey)
      .build()
  }

  private fun createLogExporter(
    projectId: String,
    googleAppId: String,
    apiKey: String,
  ): OtlpHttpLogRecordExporter {
    val logsEndpoint =
      "$BASE_ENDPOINT/v1/projects/$projectId/apps/$googleAppId/locations/global/logs"
    Log.d("OpenTelemetryManager", "Picking telemetry logs endpoint: $logsEndpoint")
    return OtlpHttpLogRecordExporter.builder()
      .setEndpoint(logsEndpoint)
      .addHeader("X-Goog-Api-Key", apiKey)
      .build()
  }
}

internal fun telemetryStorageRootDir(noBackupFilesDir: File, processName: String): File {
  val base = File(noBackupFilesDir, STORAGE_DIR_NAME)
  return if (processName.isBlank()) base else File(base, sanitizeProcessName(processName))
}

internal fun sanitizeProcessName(processName: String): String {
  if (processName.length > MAX_UNHASHED_PROCESS_NAME_LENGTH) {
    return sha1Hex(processName)
  }
  val sanitized = processName.replace(UNSAFE_FILENAME_CHAR_REGEX, "_")
  return if (sanitized == "." || sanitized == "..") sha1Hex(processName) else sanitized
}

internal fun resolveProcessName(context: Context): String {
  // Avoid Process.myProcessName() on Android 13 because some OEM builds omit it.
  val processName =
    when {
      Build.VERSION.SDK_INT > Build.VERSION_CODES.TIRAMISU -> Process.myProcessName()
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> Application.getProcessName()
      else -> null
    }
  return processName?.takeIf { it.isNotBlank() }
    ?: (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
      ?.runningAppProcesses
      ?.firstOrNull { it.pid == Process.myPid() }
      ?.processName
      .orEmpty()
}

private fun sha1Hex(value: String): String =
  MessageDigest.getInstance("SHA-1").digest(value.toByteArray(Charsets.UTF_8)).joinToString(
    separator = ""
  ) {
    "%02x".format(Locale.US, it)
  }

// region Helper

/**
 * Sealed class configurations defining strict caps and capacities for memory-mapped allocations.
 */
internal sealed class MmapConfig {
  abstract val maxSpans: Int
  abstract val maxAttributes: Int

  data class Small(override val maxSpans: Int = 100, override val maxAttributes: Int = 16) :
    MmapConfig()

  data class Medium(override val maxSpans: Int = 500, override val maxAttributes: Int = 64) :
    MmapConfig()

  data class Large(override val maxSpans: Int = 1000, override val maxAttributes: Int = 128) :
    MmapConfig()
}

/**
 * MmapSize Enum pointing to sealed configurations to cleanly expose limit properties to Kotlin
 * codebases.
 */
internal enum class MmapSize(val config: MmapConfig) {
  SMALL(MmapConfig.Small()),
  MEDIUM(MmapConfig.Medium()),
  LARGE(MmapConfig.Large()),
}

// endregion
