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

package com.google.firebase.crashlytics.internal.common;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;

import com.google.firebase.components.Component;
import com.google.firebase.components.Dependency;
import com.google.firebase.components.Qualified;
import com.google.firebase.crashlytics.CrashlyticsRegistrar;
import com.google.firebase.crashlytics.FirebaseCrashlytics;
import com.google.firebase.crashlytics.internal.AppQualitySessionSource;
import com.google.firebase.crashlytics.internal.persistence.FileStore;
import com.google.firebase.sessions.api.SessionSubscriber.SessionDetails;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class AppQualitySessionSourceRobolectricTest {

  private CrashlyticsAppQualitySessionsSubscriber subscriber;

  @Before
  public void setUp() {
    subscriber =
        new CrashlyticsAppQualitySessionsSubscriber(
            mock(DataCollectionArbiter.class), mock(FileStore.class));
  }

  @Test
  public void onSessionChanged_forwardsUpdatesInOrder() {
    List<String> received = new ArrayList<>();
    subscriber.registerListener(received::add);

    subscriber.onSessionChanged(new SessionDetails("aqs-1"));
    subscriber.onSessionChanged(new SessionDetails("aqs-2"));

    assertThat(received).containsExactly("aqs-1", "aqs-2").inOrder();
  }

  @Test
  public void registerListener_afterSessionChanged_replaysLatestIdImmediately() {
    subscriber.onSessionChanged(new SessionDetails("aqs-1"));
    subscriber.onSessionChanged(new SessionDetails("aqs-2"));

    List<String> received = new ArrayList<>();
    subscriber.registerListener(received::add);
    subscriber.onSessionChanged(new SessionDetails("aqs-3"));

    assertThat(received).containsExactly("aqs-2", "aqs-3").inOrder();
  }

  @Test
  public void onSessionChanged_ignoresDuplicateConsecutiveIds() {
    List<String> received = new ArrayList<>();
    subscriber.registerListener(received::add);

    subscriber.onSessionChanged(new SessionDetails("aqs-1"));
    subscriber.onSessionChanged(new SessionDetails("aqs-1"));
    subscriber.onSessionChanged(new SessionDetails("aqs-2"));

    assertThat(received).containsExactly("aqs-1", "aqs-2").inOrder();
  }

  @Test
  public void registerListener_ignoresDuplicateListenerRegistration() {
    List<String> received = new ArrayList<>();
    AppQualitySessionSource.Listener listener = received::add;
    subscriber.onSessionChanged(new SessionDetails("aqs-1"));

    subscriber.registerListener(listener);
    subscriber.registerListener(listener);
    subscriber.onSessionChanged(new SessionDetails("aqs-2"));

    assertThat(received).containsExactly("aqs-1", "aqs-2").inOrder();
  }

  @Test
  public void onSessionChanged_isolatesFailingListener() {
    List<String> received = new ArrayList<>();
    subscriber.registerListener(
        id -> {
          throw new IllegalStateException("boom");
        });
    subscriber.registerListener(received::add);

    subscriber.onSessionChanged(new SessionDetails("aqs-1"));

    assertThat(received).containsExactly("aqs-1");
  }

  @Test
  public void crashlyticsRegistrar_exposesAppQualitySessionSourceComponent() {
    CrashlyticsRegistrar registrar = new CrashlyticsRegistrar();
    Component<?> sourceComponent = null;
    for (Component<?> component : registrar.getComponents()) {
      if (component
          .getProvidedInterfaces()
          .contains(Qualified.unqualified(AppQualitySessionSource.class))) {
        sourceComponent = component;
        break;
      }
    }

    assertThat(sourceComponent).isNotNull();
    assertThat(sourceComponent.getDependencies())
        .contains(Dependency.required(FirebaseCrashlytics.class));
  }
}
