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

package com.google.firebase;

import static com.google.common.truth.Truth.assertThat;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.google.android.gms.common.api.internal.BackgroundDetector;
import com.google.firebase.components.Component;
import com.google.firebase.components.ComponentRegistrar;
import com.google.firebase.testing.FirebaseAppRule;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Unit tests for the initialization of the default {@link FirebaseApp} from string resources. */
@RunWith(AndroidJUnit4.class)
public class FirebaseAppInitializationTest {
  private static final String GOOGLE_APP_ID = "1:855246033427:android:6e48bff8253f3f6e6e";
  private static final int GOOGLE_APP_ID_RESOURCE = 1;

  @Rule public FirebaseAppRule firebaseAppRule = new FirebaseAppRule();

  @Before
  public void setUp() {
    bringAppToForeground();
  }

  @After
  public void tearDown() {
    EagerComponentRegistrar.onCreateComponent = () -> {};
    bringAppToForeground();
  }

  @Test
  public void initializeApp_shouldNotBlockBackgroundStateChangeWhileInitializingComponents() {
    CountDownLatch stateChanged = new CountDownLatch(1);
    AtomicBoolean stateChangedInTime = new AtomicBoolean();
    EagerComponentRegistrar.onCreateComponent =
        () -> {
          // Stands in for the main thread. It holds the lock of BackgroundDetector until all of its
          // listeners, including the one of FirebaseApp, have returned.
          Thread mainThread =
              new Thread(
                  () -> {
                    BackgroundDetector.getInstance()
                        .onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN);
                    stateChanged.countDown();
                  });
          mainThread.start();
          try {
            stateChangedInTime.set(stateChanged.await(5, SECONDS));
          } catch (InterruptedException e) {
            throw new AssertionError(e);
          }
        };

    FirebaseApp app = FirebaseApp.initializeApp(createContextWithOptions());

    assertThat(app).isSameInstanceAs(FirebaseApp.getInstance());
    assertThat(stateChangedInTime.get()).isTrue();
  }

  private static void bringAppToForeground() {
    BackgroundDetector.getInstance().onActivityResumed(null);
  }

  /** Returns a context that has the options of the default app in its string resources. */
  private static Context createContextWithOptions() {
    Resources resources = mock(Resources.class);
    when(resources.getIdentifier(eq("google_app_id"), eq("string"), any()))
        .thenReturn(GOOGLE_APP_ID_RESOURCE);
    when(resources.getString(GOOGLE_APP_ID_RESOURCE)).thenReturn(GOOGLE_APP_ID);
    return new ContextWrapper(ApplicationProvider.getApplicationContext()) {
      @Override
      public Resources getResources() {
        return resources;
      }
    };
  }

  /** Registers a component that is initialized together with the default app. */
  public static class EagerComponentRegistrar implements ComponentRegistrar {
    private static volatile Runnable onCreateComponent = () -> {};

    @Override
    public List<Component<?>> getComponents() {
      return Collections.singletonList(
          Component.builder(EagerComponent.class)
              .eagerInDefaultApp()
              .factory(
                  container -> {
                    onCreateComponent.run();
                    return new EagerComponent();
                  })
              .build());
    }

    private static class EagerComponent {}
  }
}
