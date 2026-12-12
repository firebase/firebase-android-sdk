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

import com.google.testing.junit.testparameterinjector.TestParameter
import com.google.testing.junit.testparameterinjector.TestParameterInjector
import com.google.testing.junit.testparameterinjector.TestParameterValuesProvider
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome.SUCCESS
import org.hamcrest.CoreMatchers.containsString
import org.hamcrest.MatcherAssert.assertThat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * Regression tests for buildscript classpath compatibility between the App Distribution Gradle
 * plugin and AGP, specifically https://github.com/firebase/firebase-android-sdk/issues/6634.
 *
 * Unlike [TestGroovyBuild], which injects the plugin via `classpath files(...)` (bypassing Gradle
 * dependency conflict resolution), these tests resolve the locally published plugin by Maven
 * coordinate so transitive `io.grpc` dependencies are resolved together with AGP's dependencies.
 */
@RunWith(TestParameterInjector::class)
class AgpClasspathCompatibilityTest {
  @get:Rule val projectDir = TemporaryFolder()

  data class Versions(val gradle: String, val agp: String)

  class AgpWithBuildscriptUtpVersionsProvider : TestParameterValuesProvider() {
    override fun provideValues(context: Context): List<Versions> =
      listOf(
        // Exact versions reported in https://github.com/firebase/firebase-android-sdk/issues/6634
        // (AGP 8.8.0 depends on io.grpc 1.57.0).
        Versions(gradle = "8.12", agp = "8.8.0"),
        // Latest AGP 8.x before UTP was isolated in a Gradle WorkAction in AGP 9.0.0
        // (AGP 8.13.2 depends on io.grpc 1.69.1, including grpc-inprocess).
        Versions(gradle = "8.14.5", agp = "8.13.2"),
      )
  }

  /**
   * Verifies that AGP's UTP gRPC result listener server can start when the plugin is on the same
   * buildscript classpath, reproducing the `NoClassDefFoundError:
   * io/grpc/InternalGlobalInterceptors` from #6634 without needing a connected Android device.
   */
  @Test
  fun utpGrpcServerStarts_withPluginOnBuildscriptClasspath(
    @TestParameter(valuesProvider = AgpWithBuildscriptUtpVersionsProvider::class) versions: Versions
  ) {
    writeProjectFiles(agpVersion = versions.agp)

    val result =
      GradleRunner.create()
        .withProjectDir(projectDir.root)
        .withGradleVersion(versions.gradle)
        .withArguments(":app:verifyUtpGrpcServer", "--stacktrace")
        .build()

    assertEquals(SUCCESS, result.task(":app:verifyUtpGrpcServer")?.outcome)
    assertThat(result.output, containsString("Started UTP gRPC server on port"))
  }

  /**
   * Verifies that all resolved `io.grpc` artifacts on the buildscript classpath share a single
   * version. Mixing versions (e.g. `grpc-api` upgraded via `google-http-client` -> `grpc-context`
   * while `grpc-core` stays on AGP's older version) was the root cause of #6634.
   */
  @Test
  fun buildscriptGrpcDependencies_areAligned(
    @TestParameter(valuesProvider = AgpWithBuildscriptUtpVersionsProvider::class) versions: Versions
  ) {
    writeProjectFiles(agpVersion = versions.agp)

    val result =
      GradleRunner.create()
        .withProjectDir(projectDir.root)
        .withGradleVersion(versions.gradle)
        .withArguments(":verifyGrpcVersionAlignment", "--stacktrace")
        .build()

    assertEquals(SUCCESS, result.task(":verifyGrpcVersionAlignment")?.outcome)
    assertThat(result.output, containsString("Resolved io.grpc versions:"))
  }

  private fun writeProjectFiles(agpVersion: String) {
    projectDir.newFolder("app", "src", "main")
    projectDir
      .newFile("settings.gradle")
      .writeText(
        """
        rootProject.name = 'agp-classpath-compatibility-test'
        include ':app'
        """
          .trimIndent()
      )

    val sdkDir = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
    if (sdkDir != null) {
      projectDir.newFile("local.properties").writeText("sdk.dir=${sdkDir.replace("\\", "\\\\")}\n")
    }

    projectDir
      .newFile("app/src/main/AndroidManifest.xml")
      .writeText(
        """
        <manifest>
          <application/>
        </manifest>
        """
          .trimIndent()
      )

    projectDir
      .newFile("build.gradle")
      .writeText(
        """
        buildscript {
          repositories {
            // Resolve the plugin under test exclusively from the local Maven repo so Gradle never
            // falls back to a previously released artifact with the same version on google().
            exclusiveContent {
              forRepository {
                $mavenLocalRepo
              }
              filter {
                includeModule('com.google.firebase', 'firebase-appdistribution-gradle')
                includeGroup('com.google.firebase.appdistribution')
              }
            }
            google()
            mavenCentral()
          }
          dependencies {
            classpath 'com.android.tools.build:gradle:$agpVersion'
            classpath 'com.google.firebase:firebase-appdistribution-gradle:$pluginVersion'
          }
        }

        tasks.register('verifyGrpcVersionAlignment') {
          doLast {
            def grpcVersions = [:]
            buildscript.configurations.classpath.incoming.resolutionResult.allComponents.each { comp ->
              def id = comp.id
              if (id instanceof org.gradle.api.artifacts.component.ModuleComponentIdentifier &&
                  id.group == 'io.grpc') {
                grpcVersions[id.module] = id.version
              }
            }
            def sorted = grpcVersions.sort()
            println "Resolved io.grpc versions: ${'$'}{sorted}"
            if (sorted.isEmpty()) {
              throw new GradleException('Expected io.grpc artifacts on buildscript classpath')
            }
            if (sorted.values().toSet().size() > 1) {
              throw new GradleException(
                "Mismatched io.grpc versions on buildscript classpath: ${'$'}{sorted}"
              )
            }
          }
        }
        """
          .trimIndent()
      )

    projectDir
      .newFile("app/build.gradle")
      .writeText(
        """
        apply plugin: 'com.android.application'
        apply plugin: 'com.google.firebase.appdistribution'

        repositories {
          google()
          mavenCentral()
        }

        android {
          namespace 'firebase.app.distribution.plugin.test'
          compileSdk 30

          defaultConfig {
            applicationId 'firebase.app.distribution.plugin.test'
            minSdk 24
            versionCode 1
          }
        }

        // Exercises the UTP gRPC server startup inside connectedDebugAndroidTest without requiring
        // a connected device (AGP's BaseTestRunner returns early when no devices are attached).
        tasks.register('verifyUtpGrpcServer') {
          doLast {
            def runnerClass = Class.forName(
              'com.android.build.gradle.internal.testing.utp.UtpTestResultListenerServerRunner'
            )
            // Invoke Kotlin's synthetic default-arguments constructor to use the default
            // startServerFunc, which calls UtpTestResultListenerServer.startServer and builds the
            // Netty gRPC server.
            def ctor = runnerClass.declaredConstructors.find { it.parameterCount == 4 }
            if (ctor == null) {
              throw new GradleException(
                "Could not find default-args constructor on ${'$'}{runnerClass.name}"
              )
            }
            def runner
            try {
              runner = ctor.newInstance(null, null, 2, null)
            } catch (java.lang.reflect.InvocationTargetException e) {
              throw e.targetException
            }
            try {
              println "Started UTP gRPC server on port ${'$'}{runner.metadata.serverPort}"
            } finally {
              runner.close()
            }
          }
        }
        """
          .trimIndent()
      )
  }

  companion object {
    private val pluginVersion: String =
      System.getProperty("appdistribution.gradle.plugin.version")
        ?: error("System property 'appdistribution.gradle.plugin.version' is not set")

    private val mavenLocalRepo: String =
      System.getProperty("maven.repo.local")?.let {
        "maven { url = uri('${it.replace("\\", "\\\\")}') }"
      } ?: "mavenLocal()"
  }
}
