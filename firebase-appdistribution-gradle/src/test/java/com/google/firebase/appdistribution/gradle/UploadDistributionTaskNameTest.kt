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

import com.android.build.api.variant.ApplicationVariant
import com.google.firebase.appdistribution.gradle.AppDistributionPlugin.Companion.uploadDistributionTaskName
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

class UploadDistributionTaskNameTest {
  private val defaultLocale = Locale.getDefault()

  @After
  fun restoreDefaultLocale() {
    Locale.setDefault(defaultLocale)
  }

  @Test
  fun testUploadDistributionTaskName_capitalizesTheVariantName() {
    assertEquals("appDistributionUploadDebug", uploadDistributionTaskName(variantNamed("debug")))
    assertEquals(
      "appDistributionUploadFreeRelease",
      uploadDistributionTaskName(variantNamed("freeRelease")),
    )
  }

  @Test
  fun testUploadDistributionTaskName_doesNotDependOnTheDefaultLocale() {
    Locale.setDefault(Locale.forLanguageTag("tr-TR"))

    assertEquals(
      "appDistributionUploadInternalRelease",
      uploadDistributionTaskName(variantNamed("internalRelease")),
    )
  }

  private fun variantNamed(variantName: String): ApplicationVariant = mock {
    on { name } doReturn variantName
  }
}
