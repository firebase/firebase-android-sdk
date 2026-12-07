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

package com.google.firebase.gradle.plugins

import com.google.common.truth.Truth.assertThat
import net.ltgt.gradle.errorprone.CheckSeverity
import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.kotlin.dsl.apply
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class ErrorPronePluginTests {

  @Test
  fun `withErrorProne requested configures disabled checks including StaticOrDefaultInterfaceMethod`() {
    val root = ProjectBuilder.builder().withName("root").build()
    val subproject = ProjectBuilder.builder().withName("sub").withParent(root).build()
    root.gradle.startParameter.setTaskNames(listOf("withErrorProne"))

    root.apply<ErrorPronePlugin>()
    subproject.plugins.apply("java-library")

    assertThat(root.tasks.findByName("withErrorProne")).isNotNull()
    assertThat(subproject.plugins.hasPlugin("net.ltgt.errorprone")).isTrue()

    val compileJava = subproject.tasks.named("compileJava", JavaCompile::class.java).get()
    assertThat(compileJava.options.errorprone.excludedPaths.get())
      .isEqualTo(".*/build/generated/.*")
    assertThat(compileJava.options.errorprone.checks.get())
      .containsAtLeast(
        "JdkObsolete",
        CheckSeverity.OFF,
        "ProtoTimestampGetSecondsGetNano",
        CheckSeverity.OFF,
        "StaticOrDefaultInterfaceMethod",
        CheckSeverity.OFF,
      )
  }

  @Test
  fun `without withErrorProne does not apply errorprone to subprojects`() {
    val root = ProjectBuilder.builder().withName("root").build()
    val subproject = ProjectBuilder.builder().withName("sub").withParent(root).build()

    root.apply<ErrorPronePlugin>()
    subproject.plugins.apply("java-library")

    assertThat(root.tasks.findByName("withErrorProne")).isNotNull()
    assertThat(subproject.plugins.hasPlugin("net.ltgt.errorprone")).isFalse()
  }
}
