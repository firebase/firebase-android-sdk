/*
 * Copyright 2025 Google LLC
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

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  kotlin("jvm")
  id("firebase-java-library")
  id("maven-publish")
}

dependencies {
  implementation(libs.symbol.processing.api)
  implementation(libs.kotlinpoet.ksp)
}

firebaseLibrary {
  publishJavadoc = false
  releaseNotes {
    enabled.set(false)
    nestedHeader.set(true)
  }
}

tasks.test { useJUnitPlatform() }

// Target JVM 17 bytecode so the processor works for consumers building on JDK 17,
// even when published from a newer JDK.
kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

java {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
}
