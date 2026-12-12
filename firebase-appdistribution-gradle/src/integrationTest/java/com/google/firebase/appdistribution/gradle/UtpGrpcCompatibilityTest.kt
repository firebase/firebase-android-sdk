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

package com.google.firebase.appdistribution.gradle

import com.google.firebase.appdistribution.gradle.TestGradleProject.Companion.writeFile
import java.io.File
import java.util.Properties
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome.SUCCESS
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Regression test for https://github.com/firebase/firebase-android-sdk/issues/6634.
 *
 * In plugin 5.1.0, transitive `com.google.http-client:1.45.2` upgraded `io.grpc:grpc-context` and
 * `io.grpc:grpc-api` to 1.68.2 while AGP 8.8.0 kept `io.grpc:grpc-core` (and sibling modules) at
 * 1.57.0. Building AGP's UTP test result listener gRPC server during `connectedDebugAndroidTest`
 * then failed with `NoClassDefFoundError: io/grpc/InternalGlobalInterceptors`.
 */
class UtpGrpcCompatibilityTest {
  @get:Rule val projectDir = TemporaryFolder()

  @Test
  fun buildUtpGrpcServer_withAgp8_8_0_succeedsWithoutGrpcConflict() {
    val sdkDir =
      System.getenv("ANDROID_HOME")
        ?: System.getenv("ANDROID_SDK_ROOT")
        ?: error("ANDROID_HOME or ANDROID_SDK_ROOT must be set.")
    val pluginVersion = readPluginVersion()

    projectDir.newFolder("app", "src", "main")
    writeFile(projectDir.newFile("settings.gradle"), "include ':app'\n")
    writeFile(projectDir.newFile("local.properties"), "sdk.dir=$sdkDir\n")
    writeFile(projectDir.newFile("app/src/main/AndroidManifest.xml"), "<manifest />\n")

    // Resolve the locally published plugin by Maven coordinates (rather than flat
    // GradleRunner.withPluginClasspath() jars) so Gradle executes transitive conflict resolution
    // against AGP's buildscript classpath just like a consumer build.
    writeFile(
      projectDir.newFile("build.gradle"),
      """
      buildscript {
        repositories {
          mavenLocal {
            content {
              includeModule('com.google.firebase', 'firebase-appdistribution-gradle')
            }
          }
          google()
          mavenCentral()
        }
        dependencies {
          classpath 'com.android.tools.build:gradle:$AFFECTED_AGP_VERSION'
          classpath 'com.google.firebase:firebase-appdistribution-gradle:$pluginVersion'
        }
      }
      """
        .trimIndent(),
    )

    writeFile(
      projectDir.newFile("app/build.gradle"),
      """
      import com.android.build.gradle.internal.testing.utp.GradleAndroidTestResultListenerService
      import io.grpc.netty.NettyServerBuilder

      apply plugin: 'com.android.application'
      apply plugin: 'com.google.firebase.appdistribution'

      android {
        namespace 'firebase.app.distribution.plugin.test'
        compileSdk $COMPILE_SDK_VERSION

        defaultConfig {
          applicationId 'firebase.app.distribution.plugin.test'
          minSdk 24
          targetSdk $COMPILE_SDK_VERSION
          versionCode 1
          versionName '1.0'
        }
      }

      tasks.register('verifyUtpGrpcServer') {
        doLast {
          def grpcVersions = rootProject.buildscript.configurations.classpath
              .resolvedConfiguration.resolvedArtifacts
              .findAll { it.moduleVersion.id.group == 'io.grpc' }
              .collectEntries { [(it.moduleVersion.id.name): it.moduleVersion.id.version] }
              .sort()
          println "Resolved io.grpc artifacts on buildscript classpath: ${'$'}{grpcVersions}"

          // Mirrors UtpTestResultListenerServer construction during connectedDebugAndroidTest
          // without binding a port or requiring a connected device/emulator.
          NettyServerBuilder.forPort(0)
              .addService(new GradleAndroidTestResultListenerService(null))
              .build()
        }
      }
      """
        .trimIndent(),
    )

    val result =
      GradleRunner.create()
        .withProjectDir(projectDir.root)
        .withGradleVersion(AFFECTED_GRADLE_VERSION)
        .withArguments(":app:verifyUtpGrpcServer", "--stacktrace")
        .build()

    assertEquals(SUCCESS, result.task(":app:verifyUtpGrpcServer")?.outcome)
  }

  private fun readPluginVersion(): String {
    val properties = Properties()
    File("gradle.properties").inputStream().use(properties::load)
    return requireNotNull(properties.getProperty("version")) {
      "Missing 'version' property in firebase-appdistribution-gradle/gradle.properties."
    }
  }

  companion object {
    private const val AFFECTED_AGP_VERSION = "8.8.0"
    private const val AFFECTED_GRADLE_VERSION = "8.12"
    private const val COMPILE_SDK_VERSION = "34"
  }
}
