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

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.GetTokenResult;
import com.google.firebase.auth.internal.IdTokenListener;
import com.google.firebase.auth.internal.InternalAuthProvider;
import com.google.firebase.components.Component;
import com.google.firebase.components.ComponentRegistrar;
import com.google.firebase.internal.api.FirebaseNoSignedInUserException;
import java.util.Collections;
import java.util.List;

/**
 * Test-only {@link ComponentRegistrar} supplying an {@link InternalAuthProvider} backed by the
 * optional {@code firestoreAccessToken} instrumentation argument (b/577081204). This ensures tests
 * obtaining instances via {@code FirebaseFirestore.getInstance(app, ...)} also authenticate against
 * sandbox nightly endpoints while remaining unauthenticated when no token argument is provided.
 */
@Keep
public class TestAuthRegistrar implements ComponentRegistrar {

  @Override
  public List<Component<?>> getComponents() {
    return Collections.singletonList(
        Component.builder(InternalAuthProvider.class)
            .factory(c -> new TestInternalAuthProvider())
            .build());
  }

  private static final class TestInternalAuthProvider implements InternalAuthProvider {

    @NonNull
    @Override
    public Task<GetTokenResult> getAccessToken(boolean forceRefresh) {
      String token = TestCredentialsProvider.getFirestoreAccessToken();
      if (token == null) {
        return Tasks.forException(
            new FirebaseNoSignedInUserException("No test access token configured."));
      }
      return Tasks.forResult(new GetTokenResult(token, Collections.emptyMap()));
    }

    @Nullable
    @Override
    public String getUid() {
      return TestCredentialsProvider.getFirestoreAccessToken() != null ? "nightly-ci" : null;
    }

    @Override
    public void addIdTokenListener(@NonNull IdTokenListener listener) {}

    @Override
    public void removeIdTokenListener(@NonNull IdTokenListener listener) {}
  }
}
