/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  id("firebase-library")
  id("kotlin-android")
}

firebaseLibrary {
  libraryGroup = "appcheck"
  releaseNotes {
    name.set("{{app_check}}")
    versionName.set("appcheck")
  }
}

android {
  val compileSdkVersion: Int by rootProject
  val targetSdkVersion: Int by rootProject
  val minSdkVersion: Int by rootProject

  installation { timeOutInMs = 60 * 1000 }

  namespace = "com.google.firebase.appcheck"
  compileSdk = compileSdkVersion
  defaultConfig {
    minSdk = minSdkVersion
    multiDexEnabled = true
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
  }
  testOptions {
    targetSdk = targetSdkVersion
    unitTests { isIncludeAndroidResources = true }
  }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_1_8 } }

dependencies {
  javadocClasspath(libs.autovalue.annotations)

  api(libs.playservices.tasks)
  api(libs.firebase.annotations)
  api("com.google.firebase:firebase-appcheck-interop:18.0.0")
  api(project(":firebase-common"))
  api(libs.firebase.components)

  implementation(libs.androidx.annotation)
  implementation(libs.playservices.base)
  implementation(libs.kotlin.stdlib)

  testImplementation(project(":integ-testing")) {
    exclude(group = "com.google.firebase", module = "firebase-common")
    exclude(group = "com.google.firebase", module = "firebase-components")
  }
  testImplementation(libs.androidx.test.core)
  testImplementation(libs.androidx.test.rules)
  testImplementation(libs.truth)
  testImplementation(libs.junit)
  testImplementation(libs.mockito.core)
  testImplementation(libs.robolectric)

  androidTestImplementation(project(":appcheck:firebase-appcheck"))
  androidTestImplementation(project(":integ-testing")) {
    exclude(group = "com.google.firebase", module = "firebase-common")
    exclude(group = "com.google.firebase", module = "firebase-components")
  }
  androidTestImplementation(libs.androidx.annotation)
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.junit)
  androidTestImplementation(libs.truth)
  androidTestImplementation(libs.junit)
  androidTestImplementation(libs.mockito.core)
}

tasks.named("kotlindoc") {
  dependsOn(
    ":appcheck:firebase-appcheck-debug:kotlindoc",
    ":appcheck:firebase-appcheck-playintegrity:kotlindoc",
    ":appcheck:firebase-appcheck-recaptcha:kotlindoc",
  )
}
