// Copyright 2018 Google LLC
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.google.firebase.inappmessaging.internal;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.when;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.core.app.ApplicationProvider;
import com.google.firebase.FirebaseApp;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public class SharedPreferencesUtilsTest {

  private final String TEST_PREFERENCE = "TEST_PREF";

  @Mock private FirebaseApp firebaseApp;

  private SharedPreferences sharedPreferences;
  private SharedPreferencesUtils sharedPreferencesUtils;

  @Before
  public void setUp() {
    MockitoAnnotations.initMocks(this);
    Application application = ApplicationProvider.getApplicationContext();
    when(firebaseApp.getApplicationContext()).thenReturn(application);
    sharedPreferences =
        application.getSharedPreferences(
            SharedPreferencesUtils.PREFERENCES_PACKAGE_NAME, Context.MODE_PRIVATE);

    sharedPreferencesUtils = new SharedPreferencesUtils(firebaseApp);
  }

  @Test
  public void getAndSetBooleanPreference_correctlySetsPreference() throws Exception {
    sharedPreferencesUtils.getAndSetBooleanPreference(TEST_PREFERENCE, false);

    assertThat(sharedPreferences.contains(TEST_PREFERENCE)).isTrue();
    assertThat(sharedPreferences.getBoolean(TEST_PREFERENCE, true)).isFalse();
  }

  @Test
  public void setBooleanPreference_correctlySetsPreference() throws Exception {
    sharedPreferencesUtils.setBooleanPreference(TEST_PREFERENCE, false);

    assertThat(sharedPreferences.contains(TEST_PREFERENCE)).isTrue();
    assertThat(sharedPreferences.getBoolean(TEST_PREFERENCE, true)).isFalse();
  }

  @Test
  public void getAndSetBooleanPreference_correctlyGetsPreference() throws Exception {
    sharedPreferences.edit().putBoolean(TEST_PREFERENCE, false).commit();

    // Here we default to true but we know that the stored value is false.
    assertThat(sharedPreferencesUtils.getAndSetBooleanPreference(TEST_PREFERENCE, true)).isFalse();

    assertThat(sharedPreferences.getBoolean(TEST_PREFERENCE, true)).isFalse();
  }

  @Test
  public void getAndSetBooleanPreference_correctlyGetsPreferenceFromDefault() throws Exception {
    // Here we expect the default to be returned and stored.
    assertThat(sharedPreferencesUtils.getAndSetBooleanPreference(TEST_PREFERENCE, true)).isTrue();

    assertThat(sharedPreferences.contains(TEST_PREFERENCE)).isTrue();
    assertThat(sharedPreferences.getBoolean(TEST_PREFERENCE, false)).isTrue();
  }

  @Test
  public void getBooleanPreference_correctlyGetsPreference() throws Exception {
    sharedPreferences.edit().putBoolean(TEST_PREFERENCE, false).commit();

    // Here we default to true but we know that the stored value is false.
    assertThat(sharedPreferencesUtils.getBooleanPreference(TEST_PREFERENCE, true)).isFalse();
  }

  @Test
  public void getBooleanPreference_correctlyGetsPreferenceFromDefault() throws Exception {
    // Here we expect the default to be returned, without it being stored.
    assertThat(sharedPreferencesUtils.getBooleanPreference(TEST_PREFERENCE, true)).isTrue();

    assertThat(sharedPreferences.contains(TEST_PREFERENCE)).isFalse();
  }

  @Test
  public void clearPreference_correctlyRemovesPreference() throws Exception {
    sharedPreferencesUtils.setBooleanPreference(TEST_PREFERENCE, false);
    assertThat(sharedPreferences.contains(TEST_PREFERENCE)).isTrue();

    sharedPreferencesUtils.clearPreference(TEST_PREFERENCE);

    assertThat(sharedPreferences.contains(TEST_PREFERENCE)).isFalse();
  }
}
