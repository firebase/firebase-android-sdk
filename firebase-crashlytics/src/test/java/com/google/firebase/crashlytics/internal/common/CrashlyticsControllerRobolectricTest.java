// Copyright 2021 Google LLC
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

import static androidx.test.core.app.ApplicationProvider.getApplicationContext;
import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.robolectric.Shadows.shadowOf;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.ContextWrapper;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Looper;
import android.os.ProfilingManager;
import android.os.ProfilingTrigger;
import androidx.annotation.NonNull;
import androidx.test.core.app.ApplicationProvider;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.concurrent.TestOnlyExecutors;
import com.google.firebase.crashlytics.internal.CrashlyticsNativeComponent;
import com.google.firebase.crashlytics.internal.CrashlyticsNativeComponentDeferredProxy;
import com.google.firebase.crashlytics.internal.DevelopmentPlatformProvider;
import com.google.firebase.crashlytics.internal.analytics.AnalyticsEventLogger;
import com.google.firebase.crashlytics.internal.concurrency.CrashlyticsWorker;
import com.google.firebase.crashlytics.internal.concurrency.CrashlyticsWorkers;
import com.google.firebase.crashlytics.internal.metadata.LogFileManager;
import com.google.firebase.crashlytics.internal.metadata.UserMetadata;
import com.google.firebase.crashlytics.internal.network.ScottyUploader;
import com.google.firebase.crashlytics.internal.persistence.FileStore;
import com.google.firebase.crashlytics.internal.persistence.ResumableUploadMetadataStore;
import com.google.firebase.crashlytics.internal.persistence.ResumableUploadMetadataStore.InProgressUploadMetadata;
import com.google.firebase.crashlytics.internal.settings.Settings;
import com.google.firebase.crashlytics.internal.settings.Settings.FeatureFlagData;
import com.google.firebase.crashlytics.internal.settings.Settings.Profiling;
import com.google.firebase.crashlytics.internal.settings.Settings.SessionData;
import com.google.firebase.crashlytics.internal.settings.SettingsProvider;
import com.google.firebase.inject.Deferred;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.MockitoAnnotations;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowActivityManager;
import org.robolectric.shadows.ShadowNetworkInfo;

@RunWith(RobolectricTestRunner.class)
public class CrashlyticsControllerRobolectricTest {
  private static final String GOOGLE_APP_ID = "google:app:id";
  private static final String SESSION_ID = "session_id";
  private static final String HEAPDUMP_PATH = "profile_trigger-type-7.perfetto-java-heap-dump";

  private Context testContext;
  @Mock private IdManager idManager;
  @Mock private SettingsProvider mockSettingsProvider;
  @Mock private FileStore testFileStore;
  @Mock private SessionReportingCoordinator mockSessionReportingCoordinator;
  @Mock private DataCollectionArbiter mockDataCollectionArbiter;
  @Mock private ResumableUploadMetadataStore mockResumableUploadMetadataStore;
  @Mock private ScottyUploader mockScottyUploader;

  @Mock private FirebaseApp firebaseApp;

  private CrashlyticsWorkers crashlyticsWorkers;

  private static final CrashlyticsNativeComponent MISSING_NATIVE_COMPONENT =
      new CrashlyticsNativeComponentDeferredProxy(
          new Deferred<CrashlyticsNativeComponent>() {
            @Override
            public void whenAvailable(
                @NonNull Deferred.DeferredHandler<CrashlyticsNativeComponent> handler) {
              // no-op
            }
          });

  @Before
  public void setUp() {
    MockitoAnnotations.openMocks(this);
    testContext = getApplicationContext();
    testFileStore = new FileStore(testContext);
    crashlyticsWorkers =
        new CrashlyticsWorkers(TestOnlyExecutors.background(), TestOnlyExecutors.blocking());

    FirebaseOptions options =
        new FirebaseOptions.Builder()
            .setApiKey("api-key")
            .setApplicationId("applicationId")
            .setProjectId("projectId")
            .build();

    when(firebaseApp.getOptions()).thenReturn(options);
    when(firebaseApp.getApplicationContext()).thenReturn(testContext);
    when(mockDataCollectionArbiter.isAutomaticDataCollectionEnabled()).thenReturn(true);
    when(mockDataCollectionArbiter.waitForAutomaticDataCollectionEnabled())
        .thenReturn(Tasks.forResult(null));
    when(mockResumableUploadMetadataStore.getUpload()).thenReturn(Optional.empty());
    mockSettingsProvider(false, false, /* heapDumpCollectionEnabled= */ false);
  }

  @Test
  public void testFinalizeSessions_dataCollectionDisabled_doesNotTriggerHeapdumpUpload()
      throws Exception {
    TaskCompletionSource<Void> dataCollectionEnabled = new TaskCompletionSource<>();
    when(mockDataCollectionArbiter.isAutomaticDataCollectionEnabled()).thenReturn(false);
    when(mockDataCollectionArbiter.waitForAutomaticDataCollectionEnabled())
        .thenReturn(dataCollectionEnabled.getTask());
    mockSettingsProvider(false, false, /* heapDumpCollectionEnabled= */ true);
    CrashlyticsController controller = createController();

    crashlyticsWorkers.common.submit(() -> controller.finalizeSessions(mockSettingsProvider));
    awaitWorker(crashlyticsWorkers.common);

    verify(mockDataCollectionArbiter).waitForAutomaticDataCollectionEnabled();
    verify(mockResumableUploadMetadataStore, never()).getUpload();
  }

  @Test
  public void testFinalizeSessions_dataCollectionEnabledLater_triggersHeapdumpUpload()
      throws Exception {
    DataCollectionArbiter arbiter = new DataCollectionArbiter(firebaseApp);
    arbiter.setCrashlyticsDataCollectionEnabled(false);

    // Robolectric defaults to a connected mobile network, which is metered
    setActiveNetworkToWifi();
    mockSettingsProvider(false, false, /* heapDumpCollectionEnabled= */ true);
    CrashlyticsController controller = createController(testContext, arbiter);

    crashlyticsWorkers.common.submit(() -> controller.finalizeSessions(mockSettingsProvider));
    awaitWorker(crashlyticsWorkers.common);
    verify(mockResumableUploadMetadataStore, never()).getUpload();

    // Simulate the app enabling data collection mid-run
    arbiter.setCrashlyticsDataCollectionEnabled(true);
    awaitWorker(crashlyticsWorkers.common);

    verify(mockResumableUploadMetadataStore).getUpload();
  }

  @Test
  public void testFinalizeSessions_heapDumpSettingDisabled_doesNotTriggerHeapdumpUpload()
      throws Exception {
    setActiveNetworkToWifi();
    mockSettingsProvider(false, false, /* heapDumpCollectionEnabled= */ false);
    InProgressUploadMetadata pending =
        new InProgressUploadMetadata(SESSION_ID, ProfilingTrigger.TRIGGER_TYPE_OOM, HEAPDUMP_PATH);
    when(mockResumableUploadMetadataStore.getUpload()).thenReturn(Optional.of(pending));
    CrashlyticsController controller = createController();

    crashlyticsWorkers.common.submit(() -> controller.finalizeSessions(mockSettingsProvider));
    awaitWorker(crashlyticsWorkers.common);

    verify(mockResumableUploadMetadataStore, never()).getUpload();
    verify(mockScottyUploader, never())
        .triggerUpload(anyString(), anyString(), anyInt(), anyString(), any());
    verify(mockScottyUploader, never()).resumeUpload(anyString(), anyString(), any());
  }

  @Test
  public void
      testDeleteUnsentReports_dataCollectionDisabled_clearsHeapDumpQueueBeforeReOptInUpload()
          throws Exception {
    DataCollectionArbiter arbiter = new DataCollectionArbiter(firebaseApp);
    arbiter.setCrashlyticsDataCollectionEnabled(false);
    AtomicReference<Optional<InProgressUploadMetadata>> queued =
        new AtomicReference<>(
            Optional.of(
                new InProgressUploadMetadata(
                    SESSION_ID, ProfilingTrigger.TRIGGER_TYPE_OOM, HEAPDUMP_PATH)));
    when(mockResumableUploadMetadataStore.getUpload()).thenAnswer(invocation -> queued.get());
    when(mockResumableUploadMetadataStore.clearInProgressUploads())
        .thenAnswer(
            invocation -> {
              queued.set(Optional.empty());
              return true;
            });
    mockSettingsProvider(false, false, /* heapDumpCollectionEnabled= */ true);
    setActiveNetworkToWifi();

    CrashlyticsController controller = createController(testContext, arbiter);
    crashlyticsWorkers.common.submit(() -> controller.finalizeSessions(mockSettingsProvider));
    awaitWorker(crashlyticsWorkers.common);

    controller.deleteUnsentReports();
    arbiter.setCrashlyticsDataCollectionEnabled(true);
    awaitWorker(crashlyticsWorkers.common);

    InOrder order = inOrder(mockResumableUploadMetadataStore);
    order.verify(mockResumableUploadMetadataStore).clearInProgressUploads();
    order.verify(mockResumableUploadMetadataStore).getUpload();
    verify(mockScottyUploader, never())
        .triggerUpload(anyString(), anyString(), anyInt(), anyString(), any());
  }

  @Test
  public void testDeleteUnsentReports_beforeFinalizeSessions_thenReOptIn_clearsQueuedHeapDump()
      throws Exception {
    DataCollectionArbiter arbiter = new DataCollectionArbiter(firebaseApp);
    arbiter.setCrashlyticsDataCollectionEnabled(false);
    AtomicReference<Optional<InProgressUploadMetadata>> queued =
        new AtomicReference<>(
            Optional.of(
                new InProgressUploadMetadata(
                    SESSION_ID, ProfilingTrigger.TRIGGER_TYPE_OOM, HEAPDUMP_PATH)));
    when(mockResumableUploadMetadataStore.getUpload()).thenAnswer(invocation -> queued.get());
    when(mockResumableUploadMetadataStore.clearInProgressUploads())
        .thenAnswer(
            invocation -> {
              queued.set(Optional.empty());
              return true;
            });
    mockSettingsProvider(false, false, /* heapDumpCollectionEnabled= */ true);
    setActiveNetworkToWifi();

    CrashlyticsController controller = createController(testContext, arbiter);
    controller.deleteUnsentReports();
    arbiter.setCrashlyticsDataCollectionEnabled(true);

    crashlyticsWorkers.common.submit(() -> controller.finalizeSessions(mockSettingsProvider));
    awaitWorker(crashlyticsWorkers.common);

    InOrder order = inOrder(mockResumableUploadMetadataStore);
    order.verify(mockResumableUploadMetadataStore).clearInProgressUploads();
    order.verify(mockResumableUploadMetadataStore).getUpload();
    verify(mockScottyUploader, never())
        .triggerUpload(anyString(), anyString(), anyInt(), anyString(), any());
  }

  @Test
  public void testDeleteUnsentReports_dataCollectionEnabled_doesNotClearHeapDumpQueue()
      throws Exception {
    when(mockDataCollectionArbiter.isAutomaticDataCollectionEnabled()).thenReturn(true);
    CrashlyticsController controller = createController();

    controller.deleteUnsentReports();
    awaitWorker(crashlyticsWorkers.common);

    verify(mockResumableUploadMetadataStore, never()).clearInProgressUploads();
  }

  @Test
  public void testWriteProfilingManagerInfo_dataCollectionDisabled_preservesSettingsFlag() {
    when(mockDataCollectionArbiter.isAutomaticDataCollectionEnabled()).thenReturn(false);
    mockSettingsProvider(false, false, /* heapDumpCollectionEnabled= */ true);
    CrashlyticsController controller = createController();

    controller.writeProfilingManagerInfo(SESSION_ID, mockSettingsProvider);

    verify(mockSessionReportingCoordinator)
        .persistProfilingManagerInfo(
            eq(testContext.getFilesDir()),
            eq(SESSION_ID),
            any(LogFileManager.class),
            any(UserMetadata.class),
            any(),
            eq(true),
            eq(false));
  }

  @Test
  public void testWriteProfilingManagerInfo_dataCollectionEnabled_forwardsSettingsAndConsent() {
    when(mockDataCollectionArbiter.isAutomaticDataCollectionEnabled()).thenReturn(true);
    mockSettingsProvider(false, false, /* heapDumpCollectionEnabled= */ true);
    CrashlyticsController controller = createController();

    controller.writeProfilingManagerInfo(SESSION_ID, mockSettingsProvider);

    verify(mockSessionReportingCoordinator)
        .persistProfilingManagerInfo(
            eq(testContext.getFilesDir()),
            eq(SESSION_ID),
            any(LogFileManager.class),
            any(UserMetadata.class),
            any(),
            eq(true),
            eq(true));
  }

  @Test
  public void testEnableProfilingManagerListener_nullProfilingManagerService_doesNotThrow() {
    AtomicBoolean serviceQueried = new AtomicBoolean(false);
    Context contextWithoutProfiling =
        contextWithProfilingService(
            () -> {
              serviceQueried.set(true);
              return null;
            });
    CrashlyticsController controller =
        createController(contextWithoutProfiling, mockDataCollectionArbiter);

    controller.enableProfilingManagerListener();
    assertThat(serviceQueried.get()).isTrue();
  }

  @Test
  public void testEnableProfilingManagerListener_nullSettingsProvider_registersListener() {
    ProfilingManager mockProfilingManager = mock(ProfilingManager.class);
    Context contextWithProfiling = contextWithProfilingService(() -> mockProfilingManager);
    CrashlyticsController controller =
        createController(contextWithProfiling, mockDataCollectionArbiter);

    try (MockedConstruction<ProfilingTrigger.Builder> ignored =
        mockConstruction(
            ProfilingTrigger.Builder.class,
            (builder, context) -> when(builder.build()).thenReturn(mock(ProfilingTrigger.class)))) {
      controller.enableProfilingManagerListener();
    }

    verify(mockProfilingManager).addProfilingTriggers(any());
    verify(mockProfilingManager)
        .registerForAllProfilingResults(eq(crashlyticsWorkers.diskWrite.getExecutor()), any());
  }

  @Test
  public void testEnableProfilingManagerListener_nullSettings_registersListener() throws Exception {
    ProfilingManager mockProfilingManager = mock(ProfilingManager.class);
    Context contextWithProfiling = contextWithProfilingService(() -> mockProfilingManager);
    CrashlyticsController controller =
        createController(contextWithProfiling, mockDataCollectionArbiter);
    when(mockSettingsProvider.getSettingsSync()).thenReturn(null);

    Thread.UncaughtExceptionHandler originalDefaultHandler =
        Thread.getDefaultUncaughtExceptionHandler();
    try (MockedConstruction<ProfilingTrigger.Builder> ignored =
        mockConstruction(
            ProfilingTrigger.Builder.class,
            (builder, context) -> when(builder.build()).thenReturn(mock(ProfilingTrigger.class)))) {
      controller.enableExceptionHandling(SESSION_ID, (thread, ex) -> {}, mockSettingsProvider);
      controller.enableProfilingManagerListener();
    } finally {
      Thread.setDefaultUncaughtExceptionHandler(originalDefaultHandler);
      awaitWorker(crashlyticsWorkers.common);
    }

    verify(mockProfilingManager).addProfilingTriggers(any());
    verify(mockProfilingManager)
        .registerForAllProfilingResults(eq(crashlyticsWorkers.diskWrite.getExecutor()), any());
  }

  private Context contextWithProfilingService(Supplier<Object> serviceSupplier) {
    return new ContextWrapper(testContext) {
      @Override
      public String getSystemServiceName(Class<?> serviceClass) {
        if (ProfilingManager.class.equals(serviceClass)) {
          return Context.PROFILING_SERVICE;
        }
        return super.getSystemServiceName(serviceClass);
      }

      @Override
      public Object getSystemService(String name) {
        if (Context.PROFILING_SERVICE.equals(name)) {
          return serviceSupplier.get();
        }
        return super.getSystemService(name);
      }
    };
  }

  @Test
  public void testDoCloseSession_enabledAnrs_doesNotPersistsAppExitInfoIfItDoesntExist()
      throws Exception {
    final String sessionId = "sessionId";
    final CrashlyticsController controller = createController();

    when(mockSessionReportingCoordinator.listSortedOpenSessionIds())
        .thenReturn(new TreeSet<>(Collections.singletonList(sessionId)));
    mockSettingsProvider(true, false);

    crashlyticsWorkers.common.submit(() -> controller.doCloseSessions(mockSettingsProvider));
    awaitWorker(crashlyticsWorkers.common);

    // Since we haven't added any app exit info to the shadow activity manager, there won't exist a
    // single app exit info, and so this method won't be called.
    verify(mockSessionReportingCoordinator, never())
        .persistRelevantAppExitInfoEvent(
            eq(sessionId), any(), any(LogFileManager.class), any(UserMetadata.class));
  }

  @Test
  public void testDoCloseSession_enabledAnrs_persistsAppExitInfoIfItExists() throws Exception {
    final String sessionIdPrevious = "sessionIdPrevious";
    final String sessionId = "sessionId";
    final CrashlyticsController controller = createController();
    // Adds multiple AppExitInfos to confirm that Crashlytics loops through
    // them rather than just looking at the first.
    addAppExitInfo(ApplicationExitInfo.REASON_ANR);
    addAppExitInfo(ApplicationExitInfo.REASON_EXIT_SELF);
    List<ApplicationExitInfo> testApplicationExitInfo = getApplicationExitInfoList();

    when(mockSessionReportingCoordinator.listSortedOpenSessionIds())
        .thenReturn(new TreeSet<>(Arrays.asList(sessionId, sessionIdPrevious)));
    mockSettingsProvider(true, false);
    crashlyticsWorkers.common.submit(() -> controller.finalizeSessions(mockSettingsProvider));
    awaitWorker(crashlyticsWorkers.common);
    verify(mockSessionReportingCoordinator)
        .persistRelevantAppExitInfoEvent(
            eq(sessionIdPrevious),
            eq(testApplicationExitInfo),
            any(LogFileManager.class),
            any(UserMetadata.class));
  }

  @Test
  public void testDoCloseSession_disabledAnrs_doesNotPersistsAppExitInfo() throws Exception {
    final String sessionId = "sessionId";
    final CrashlyticsController controller = createController();

    when(mockSessionReportingCoordinator.listSortedOpenSessionIds())
        .thenReturn(new TreeSet<>(Collections.singletonList(sessionId)));
    mockSettingsProvider(false, false);
    crashlyticsWorkers.common.submit(() -> controller.doCloseSessions(mockSettingsProvider));
    awaitWorker(crashlyticsWorkers.common);
    verify(mockSessionReportingCoordinator, never())
        .persistRelevantAppExitInfoEvent(
            eq(sessionId), any(), any(LogFileManager.class), any(UserMetadata.class));
  }

  private void mockSettingsProvider(boolean collectAnrs, boolean collectBuildIds) {
    mockSettingsProvider(collectAnrs, collectBuildIds, /* heapDumpCollectionEnabled= */ false);
  }

  private void mockSettingsProvider(
      boolean collectAnrs, boolean collectBuildIds, boolean heapDumpCollectionEnabled) {
    Settings settings = createSettings(collectAnrs, collectBuildIds, heapDumpCollectionEnabled);
    when(mockSettingsProvider.getSettingsSync()).thenReturn(settings);
  }

  private static Settings createSettings(
      boolean collectAnrs, boolean collectBuildIds, boolean heapDumpCollectionEnabled) {
    return new Settings(
        0,
        new SessionData(4, 4),
        new FeatureFlagData(true, collectAnrs, collectBuildIds),
        3,
        0,
        1.0,
        1.0,
        1,
        new Profiling(heapDumpCollectionEnabled));
  }

  /** Creates a new CrashlyticsController with default options and opens a session. */
  private CrashlyticsController createController() {
    return createController(testContext, mockDataCollectionArbiter);
  }

  private CrashlyticsController createController(Context context, DataCollectionArbiter arbiter) {
    List<BuildIdInfo> buildIdInfoList = new ArrayList<>();
    buildIdInfoList.add(new BuildIdInfo("lib.so", "x86", "aabb"));
    AppData appData =
        new AppData(
            GOOGLE_APP_ID,
            "buildId",
            buildIdInfoList,
            "installerPackageName",
            "packageName",
            "versionCode",
            "versionName",
            mock(DevelopmentPlatformProvider.class));

    final CrashlyticsController controller =
        new CrashlyticsController(
            context,
            idManager,
            arbiter,
            testFileStore,
            new CrashlyticsFileMarker(CrashlyticsCore.CRASH_MARKER_FILE_NAME, testFileStore),
            appData,
            null,
            null,
            mockSessionReportingCoordinator,
            MISSING_NATIVE_COMPONENT,
            mock(AnalyticsEventLogger.class),
            mock(CrashlyticsAppQualitySessionsSubscriber.class),
            crashlyticsWorkers,
            mockResumableUploadMetadataStore,
            firebaseApp,
            mockScottyUploader);
    controller.openSession(SESSION_ID);
    return controller;
  }

  private static <T> T await(Task<T> task) throws Exception {
    long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (!task.isComplete()) {
      shadowOf(Looper.getMainLooper()).idle();
      if (System.nanoTime() >= deadlineNanos) {
        throw new AssertionError("Timed out waiting for task completion");
      }
      Thread.sleep(10);
    }
    if (!task.isSuccessful()) {
      Exception ex = task.getException();
      if (ex != null) {
        throw ex;
      }
      throw new AssertionError("Task failed without exception");
    }
    return task.getResult();
  }

  private static void awaitWorker(CrashlyticsWorker worker) throws Exception {
    await(worker.submit(() -> {}));
  }

  @SuppressWarnings("deprecation") // Robolectric's metered check still keys off NetworkInfo
  private void setActiveNetworkToWifi() {
    ConnectivityManager connectivityManager =
        (ConnectivityManager) testContext.getSystemService(Context.CONNECTIVITY_SERVICE);
    shadowOf(connectivityManager)
        .setActiveNetworkInfo(
            ShadowNetworkInfo.newInstance(
                NetworkInfo.DetailedState.CONNECTED,
                ConnectivityManager.TYPE_WIFI,
                /* subType= */ 0,
                /* isAvailable= */ true,
                NetworkInfo.State.CONNECTED));
  }

  private void addAppExitInfo(int reason) {
    ActivityManager activityManager =
        (ActivityManager)
            ApplicationProvider.getApplicationContext().getSystemService(Context.ACTIVITY_SERVICE);
    ActivityManager.RunningAppProcessInfo runningAppProcessInfo =
        activityManager.getRunningAppProcesses().get(0);
    shadowOf(activityManager)
        .addApplicationExitInfo(
            ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
                .setRealUid(runningAppProcessInfo.pid)
                .setProcessName(runningAppProcessInfo.processName)
                .setReason(reason)
                .setStatus(1)
                .build());
  }

  private List<ApplicationExitInfo> getApplicationExitInfoList() {
    ActivityManager activityManager =
        (ActivityManager)
            ApplicationProvider.getApplicationContext().getSystemService(Context.ACTIVITY_SERVICE);
    return activityManager.getHistoricalProcessExitReasons(null, 0, 0);
  }
}
