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

import androidx.annotation.Keep
import com.google.firebase.FirebaseApp
import com.google.firebase.components.Component
import com.google.firebase.components.ComponentRegistrar
import com.google.firebase.components.Dependency
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.platforminfo.LibraryVersionComponent

/**
 * [ComponentRegistrar] for setting up [FirebaseCrashlyticsTelemetry] and its internal dependencies.
 *
 * @hide
 */
@Keep
internal class FirebaseCrashlyticsTelemetryRegistrar : ComponentRegistrar {
  override fun getComponents() =
    listOf(
      Component.builder(FirebaseCrashlyticsTelemetry::class.java)
        .name(LIBRARY_NAME)
        .add(Dependency.required(FirebaseApp::class.java))
        .add(Dependency.required(FirebaseCrashlytics::class.java))
        .factory { container ->
          FirebaseCrashlyticsTelemetry(
            OpenTelemetryManager.create(
              container.get(FirebaseApp::class.java),
              container.get(FirebaseCrashlytics::class.java),
            )
          )
        }
        .eagerInDefaultApp()
        .build(),
      LibraryVersionComponent.create(LIBRARY_NAME, BuildConfig.VERSION_NAME),
    )

  private companion object {
    const val LIBRARY_NAME = "firebase-crashlytics-telemetry"
  }
}
