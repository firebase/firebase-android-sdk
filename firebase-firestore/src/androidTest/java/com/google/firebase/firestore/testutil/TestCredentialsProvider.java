// Copyright 2026 Google LLC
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

package com.google.firebase.firestore.testutil;

import android.os.Bundle;
import androidx.annotation.Nullable;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;

/**
 * A test-only CredentialsProvider that supplies an optional OAuth2 access token passed via the
 * {@code firestoreAccessToken} AndroidJUnitRunner instrumentation argument (used to authenticate
 * nightly CI tests against protected sandbox endpoints, b/577081204). When unset or
 * empty, behaves identically to {@link EmptyCredentialsProvider}.
 */
public class TestCredentialsProvider extends EmptyCredentialsProvider {

  public static final String ACCESS_TOKEN_ARG = "firestoreAccessToken";

  @Nullable
  public static String getFirestoreAccessToken() {
    try {
      Bundle args = InstrumentationRegistry.getArguments();
      if (args == null) {
        return null;
      }
      String token = args.getString(ACCESS_TOKEN_ARG);
      return (token == null || token.isEmpty()) ? null : token;
    } catch (IllegalStateException e) {
      return null;
    }
  }

  @Override
  public Task<String> getToken() {
    return Tasks.forResult(getFirestoreAccessToken());
  }
}
