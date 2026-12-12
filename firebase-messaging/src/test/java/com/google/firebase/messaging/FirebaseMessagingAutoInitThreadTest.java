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
package com.google.firebase.messaging;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import androidx.test.core.app.ApplicationProvider;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.events.Subscriber;
import com.google.firebase.installations.FirebaseInstallationsApi;
import com.google.firebase.messaging.testing.FakeScheduledExecutorService;
import com.google.firebase.messaging.testing.FirebaseIidRoboTestHelper;
import com.google.firebase.messaging.testing.MessagingTestHelper;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.LooperMode;

/** Auto-init thread checks intentionally use the real Google Play services Preconditions. */
@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public final class FirebaseMessagingAutoInitThreadTest {
  private static final String CACHED_FID = "cached-installation-id";
  private final Queue<Runnable> initTasks = new ConcurrentLinkedQueue<>();
  private final FirebaseInstallationsApi installations = mock(FirebaseInstallationsApi.class);
  private final GmsRpc rpc = mock(GmsRpc.class);
  private final FakeScheduledExecutorService syncTasks = new FakeScheduledExecutorService();
  private Application context;
  private FirebaseApp app;
  private FirebaseMessaging messaging;

  @Before
  public void setUp() {
    synchronized (FirebaseMessaging.class) {
      FirebaseMessaging.syncExecutor = syncTasks;
    }
    context = ApplicationProvider.getApplicationContext();
    FirebaseIidRoboTestHelper.addGmsCorePackageInfo();
    FirebaseApp.clearInstancesForTest();
    MessagingTestHelper.clearIidState(context);
    FirebaseMessaging.clearStoreForTest();
    context
        .getSharedPreferences("com.google.firebase.messaging", Context.MODE_PRIVATE)
        .edit()
        .clear()
        .commit();
    Bundle metadata = manifestMetadata();
    metadata.putBoolean("firebase_messaging_auto_init_enabled", false);
    metadata.putBoolean("firebase_messaging_installation_id_enabled", true);
    app =
        FirebaseApp.initializeApp(
            context,
            new FirebaseOptions.Builder()
                .setApplicationId(FirebaseIidRoboTestHelper.APP_ID)
                .setProjectId(FirebaseIidRoboTestHelper.PROJECT_ID)
                .setApiKey(FirebaseIidRoboTestHelper.API_KEY)
                .setGcmSenderId(FirebaseIidRoboTestHelper.SENDER_ID)
                .build());
    when(installations.getId()).thenReturn(Tasks.forResult(CACHED_FID));
    when(rpc.setRetainProxiedNotifications(anyBoolean())).thenReturn(Tasks.forResult(null));
    when(rpc.getProxyNotificationData()).thenReturn(Tasks.forResult(null));
  }

  @After
  public void tearDown() {
    synchronized (FirebaseMessaging.class) {
      FirebaseMessaging.syncExecutor = null;
    }
    FirebaseMessaging.clearStoreForTest();
    FirebaseApp.clearInstancesForTest();
  }

  @Test
  public void enableAutoInit_matchingCachedFid_checksOnWorker() throws Exception {
    createMessaging(CACHED_FID);
    assertThat(Looper.myLooper()).isEqualTo(Looper.getMainLooper());

    messaging.setAutoInitEnabled(true);

    assertThat(messaging.isAutoInitEnabled()).isTrue();
    verify(installations, never()).getId();
    runInitTasksOnWorker();
    verify(installations, atLeastOnce()).getId();
    assertThat(syncTasks.isEmpty()).isTrue();
  }

  @Test
  public void enableAutoInit_changedCachedFid_schedulesSyncOnWorker() throws Exception {
    createMessaging("previous-installation-id");

    messaging.setAutoInitEnabled(true);

    assertThat(messaging.isAutoInitEnabled()).isTrue();
    verify(installations, never()).getId();
    runInitTasksOnWorker();
    verify(installations, atLeastOnce()).getId();
    assertThat(syncTasks.hasNextScheduledTask()).isTrue();
  }

  @Test
  public void disableAutoInit_cachedFid_doesNotCheckRegistration() throws Exception {
    createMessaging(CACHED_FID);

    messaging.setAutoInitEnabled(false);
    runInitTasksOnWorker();

    assertThat(messaging.isAutoInitEnabled()).isFalse();
    verify(installations, never()).getId();
    assertThat(syncTasks.isEmpty()).isTrue();
  }

  @Test
  public void enableAutoInit_cachedLegacyToken_doesNotFetchFid() throws Exception {
    manifestMetadata().putBoolean("firebase_messaging_installation_id_enabled", false);
    createMessaging("legacy-registration-token-longer-than-22-characters");

    messaging.setAutoInitEnabled(true);
    runInitTasksOnWorker();

    assertThat(messaging.isAutoInitEnabled()).isTrue();
    verify(installations, never()).getId();
    assertThat(syncTasks.isEmpty()).isTrue();
  }

  private Bundle manifestMetadata() {
    return shadowOf(context.getPackageManager())
        .getInternalMutablePackageInfo(context.getPackageName())
        .applicationInfo
        .metaData;
  }

  private void createMessaging(String token) {
    Metadata metadata = mock(Metadata.class);
    when(metadata.getAppVersionCode()).thenReturn("appVersion");
    new Store(context).saveToken("", Metadata.getDefaultSenderId(app), token, "appVersion");
    messaging =
        new FirebaseMessaging(
            app,
            null,
            () -> null,
            mock(Subscriber.class),
            metadata,
            rpc,
            installations,
            Runnable::run,
            initTasks::add,
            Runnable::run);
  }

  private void runInitTasksOnWorker() throws Exception {
    ExecutorService worker = Executors.newSingleThreadExecutor();
    try {
      worker
          .submit(
              () -> {
                Runnable task;
                while ((task = initTasks.poll()) != null) {
                  task.run();
                }
              })
          .get(5, TimeUnit.SECONDS);
    } finally {
      worker.shutdownNow();
    }
  }
}
