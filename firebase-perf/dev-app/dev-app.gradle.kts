@file:Suppress("DEPRECATION") // App projects should still use FirebaseTestLabPlugin.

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

import com.google.firebase.gradle.plugins.ci.device.FirebaseTestLabExtension
import com.google.firebase.gradle.plugins.ci.device.FirebaseTestLabPlugin

plugins {
  id("com.android.application")
  // Firebase performance plugin, the relevant dependency is specified in "plugins/build.gradle.kts"
  id("com.google.firebase.firebase-perf")
  id("copy-google-services")
}

apply<FirebaseTestLabPlugin>()

configure<FirebaseTestLabExtension> {
  device("model=Pixel2,version=28,locale=en,orientation=portrait")
}

android {
  val compileSdkVersion: Int by rootProject
  val targetSdkVersion: Int by rootProject
  val minSdkVersion: Int by rootProject

  compileSdk = compileSdkVersion

  namespace = "com.googletest.firebase.perf.testapp"
  buildFeatures { buildConfig = true }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
  }

  // Specifies the build type that the Android plugin should use to run the instrumentation tests.
  // TL;DR Configure what build types should Firebase Test Lab (FTL) runs your tests on.
  // https://bit.ly/3j1smXH
  //
  // Note: Currently we can only run tests against one build type
  // (see https://stackoverflow.com/a/18064368) and the current Infra setup only supports "release"
  // builds (see https://bityl.co/3DUi and https://bityl.co/3DUl).
  testBuildType = "release"

  lint { abortOnError = true }

  defaultConfig {
    // NOTE: This can be different than the package name.
    // https://developer.android.com/studio/build/application-id.html
    applicationId = "com.googletest.firebase.perf.testapp"

    minSdk = minSdkVersion
    targetSdk = targetSdkVersion
    versionCode = 3
    versionName = "3.0"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    proguardFiles("proguard-rules.pro")

    // Enabling multidex support.
    multiDexEnabled = true
  }

  buildTypes {
    // This is so we can build the "release" variant for the "dev-app" (and the SDK) without
    // needing to have the app signed.
    release { initWith(getByName("debug")) }

    create("aggressive") {
      isDebuggable = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules-aggressive.pro",
      )
      signingConfig = signingConfigs.getByName("debug")
      matchingFallbacks += listOf("release")
    }
  }

  useLibrary("org.apache.http.legacy")
}

dependencies {
  val latestReleasedVersion: String by project

  // Firebase Deps
  if (project.hasProperty("fireperfBuildForAutopush")) {
    println("Building with HEAD version ':firebase-perf' of SDK")
    implementation(project(":firebase-perf"))
    implementation(libs.firebase.common)
    implementation(project(":firebase-config"))
  } else {
    println("Building with latest public version ':firebase-perf:$latestReleasedVersion' of SDK")
    implementation("com.google.firebase:firebase-perf:$latestReleasedVersion")
  }

  // Google Deps
  implementation(libs.androidx.annotation)
  implementation("androidx.multidex:multidex:2.0.1")
  implementation(libs.playservices.tasks)
  implementation(libs.androidx.appcompat)
  implementation(libs.androidx.constraintlayout)
  implementation("androidx.vectordrawable:vectordrawable:1.1.0")
  implementation("androidx.lifecycle:lifecycle-livedata:2.6.2")
  implementation("androidx.lifecycle:lifecycle-viewmodel:2.6.2")
  implementation("androidx.navigation:navigation-fragment:2.5.1")
  implementation("androidx.navigation:navigation-ui:2.5.1")
  implementation(libs.material)

  // 3rd party Deps
  implementation(libs.okhttp)
  implementation("com.github.bumptech.glide:glide:4.12.0")

  // Integration Test Deps
  androidTestImplementation(libs.junit)
  androidTestImplementation("androidx.test:rules:1.4.0")
  androidTestImplementation("androidx.test:runner:1.4.0")
  androidTestImplementation("androidx.test.espresso:espresso-core:3.4.0")
  androidTestImplementation("com.google.truth:truth:1.1.2")
  androidTestImplementation("com.google.truth.extensions:truth-java8-extension:1.0.1")
}
