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

import com.google.common.truth.Truth.assertThat
import com.google.firebase.annotations.concurrent.Background
import com.google.firebase.annotations.concurrent.Blocking
import com.google.firebase.components.Dependency
import com.google.firebase.components.Qualified
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.crashlytics.internal.common.CommonUtils
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class OpenTelemetryManagerTest {

  @Test
  fun telemetryStorageRootDir_scopesStoragePerProcessUnderNoBackupFilesDir(
    @TempDir noBackupDir: File
  ) {
    val mainDir = telemetryStorageRootDir(noBackupDir, "com.example.app")
    val workerDir = telemetryStorageRootDir(noBackupDir, "com.example.app:push")

    assertThat(mainDir)
      .isEqualTo(File(File(noBackupDir, ".crashlytics.telemetry.v1"), "com.example.app"))
    assertThat(workerDir)
      .isEqualTo(File(File(noBackupDir, ".crashlytics.telemetry.v1"), "com.example.app_push"))
    assertThat(mainDir).isNotEqualTo(workerDir)
    assertThat(telemetryStorageRootDir(noBackupDir, ""))
      .isEqualTo(File(noBackupDir, ".crashlytics.telemetry.v1"))
    assertThat(telemetryStorageRootDir(noBackupDir, "   "))
      .isEqualTo(File(noBackupDir, ".crashlytics.telemetry.v1"))
  }

  @Test
  fun sanitizeProcessName_replacesUnsafeCharsAndHashesLongOrDotNames() {
    assertThat(sanitizeProcessName("com.example.app")).isEqualTo("com.example.app")
    assertThat(sanitizeProcessName("com.example.app:remote_1"))
      .isEqualTo("com.example.app_remote_1")

    val longName = "com.example.very.long.package.name:background_worker"
    assertThat(longName.length).isGreaterThan(40)
    assertThat(sanitizeProcessName(longName)).isEqualTo(CommonUtils.sha1(longName))
    assertThat(sanitizeProcessName(".")).isEqualTo(CommonUtils.sha1("."))
    assertThat(sanitizeProcessName("..")).isEqualTo(CommonUtils.sha1(".."))
  }

  @Test
  fun registrar_requiresFirebaseCrashlytics() {
    val component =
      FirebaseCrashlyticsTelemetryRegistrar().getComponents().single {
        it.providedInterfaces.contains(
          Qualified.unqualified(FirebaseCrashlyticsTelemetry::class.java)
        )
      }

    assertThat(component.dependencies)
      .contains(Dependency.required(FirebaseCrashlytics::class.java))
  }

  @Test
  fun registrar_requiresBackgroundAndBlockingDispatchers() {
    val component =
      FirebaseCrashlyticsTelemetryRegistrar().getComponents().single {
        it.providedInterfaces.contains(
          Qualified.unqualified(FirebaseCrashlyticsTelemetry::class.java)
        )
      }

    assertThat(component.dependencies)
      .containsAtLeast(
        Dependency.required(
          Qualified.qualified(Background::class.java, CoroutineDispatcher::class.java)
        ),
        Dependency.required(
          Qualified.qualified(Blocking::class.java, CoroutineDispatcher::class.java)
        ),
      )
  }
}
