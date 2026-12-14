// Copyright 2020 Google LLC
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

import android.annotation.SuppressLint;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.os.Build.VERSION_CODES;
import android.os.Build.VERSION_CODES_FULL;
import android.os.ProfilingTrigger;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.annotation.VisibleForTesting;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.crashlytics.internal.Logger;
import com.google.firebase.crashlytics.internal.concurrency.CrashlyticsWorkers;
import com.google.firebase.crashlytics.internal.metadata.EventMetadata;
import com.google.firebase.crashlytics.internal.metadata.LogFileManager;
import com.google.firebase.crashlytics.internal.metadata.UserMetadata;
import com.google.firebase.crashlytics.internal.model.CrashlyticsReport;
import com.google.firebase.crashlytics.internal.model.CrashlyticsReport.CustomAttribute;
import com.google.firebase.crashlytics.internal.model.CrashlyticsReport.FilesPayload;
import com.google.firebase.crashlytics.internal.model.CrashlyticsReport.ProfilingManagerInfo;
import com.google.firebase.crashlytics.internal.persistence.CrashlyticsReportPersistence;
import com.google.firebase.crashlytics.internal.persistence.FileStore;
import com.google.firebase.crashlytics.internal.persistence.ResumableUploadMetadataStore;
import com.google.firebase.crashlytics.internal.send.DataTransportCrashlyticsReportSender;
import com.google.firebase.crashlytics.internal.settings.SettingsProvider;
import com.google.firebase.crashlytics.internal.stacktrace.StackTraceTrimmingStrategy;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.concurrent.Executor;
import java.util.function.Predicate;

/**
 * This class coordinates Crashlytics session data capture and persistence, as well as sending of
 * reports to Firebase Crashlytics.
 */
public class SessionReportingCoordinator {

  private static final String EVENT_TYPE_CRASH = "crash";
  private static final String EVENT_TYPE_LOGGED = "error";
  private static final int EVENT_THREAD_IMPORTANCE = 4;
  private static final int MAX_CHAINED_EXCEPTION_DEPTH = 8;
  private static final int DEFAULT_BUFFER_SIZE = 8192;

  public static SessionReportingCoordinator create(
      Context context,
      IdManager idManager,
      FileStore fileStore,
      AppData appData,
      LogFileManager logFileManager,
      UserMetadata userMetadata,
      StackTraceTrimmingStrategy stackTraceTrimmingStrategy,
      SettingsProvider settingsProvider,
      OnDemandCounter onDemandCounter,
      CrashlyticsAppQualitySessionsSubscriber sessionsSubscriber,
      CrashlyticsWorkers crashlyticsWorkers,
      ResumableUploadMetadataStore resumableUploadMetadataStore) {
    final CrashlyticsReportDataCapture dataCapture =
        new CrashlyticsReportDataCapture(
            context, idManager, appData, stackTraceTrimmingStrategy, settingsProvider);
    final CrashlyticsReportPersistence reportPersistence =
        new CrashlyticsReportPersistence(fileStore, settingsProvider, sessionsSubscriber);
    final DataTransportCrashlyticsReportSender reportSender =
        DataTransportCrashlyticsReportSender.create(context, settingsProvider, onDemandCounter);
    return new SessionReportingCoordinator(
        dataCapture,
        reportPersistence,
        reportSender,
        logFileManager,
        userMetadata,
        idManager,
        crashlyticsWorkers,
        resumableUploadMetadataStore);
  }

  private final CrashlyticsReportDataCapture dataCapture;
  private final CrashlyticsReportPersistence reportPersistence;
  private final DataTransportCrashlyticsReportSender reportsSender;
  private final LogFileManager logFileManager;
  private final UserMetadata reportMetadata;
  private final IdManager idManager;

  private final CrashlyticsWorkers crashlyticsWorkers;

  private final ResumableUploadMetadataStore resumableUploadMetadataStore;

  SessionReportingCoordinator(
      CrashlyticsReportDataCapture dataCapture,
      CrashlyticsReportPersistence reportPersistence,
      DataTransportCrashlyticsReportSender reportsSender,
      LogFileManager logFileManager,
      UserMetadata reportMetadata,
      IdManager idManager,
      CrashlyticsWorkers crashlyticsWorkers,
      ResumableUploadMetadataStore resumableUploadMetadataStore) {
    this.dataCapture = dataCapture;
    this.reportPersistence = reportPersistence;
    this.reportsSender = reportsSender;
    this.logFileManager = logFileManager;
    this.reportMetadata = reportMetadata;
    this.idManager = idManager;
    this.crashlyticsWorkers = crashlyticsWorkers;
    this.resumableUploadMetadataStore = resumableUploadMetadataStore;
  }

  public void onBeginSession(@NonNull String sessionId, long timestampSeconds) {
    final CrashlyticsReport capturedReport =
        dataCapture.captureReportData(sessionId, timestampSeconds);

    reportPersistence.persistReport(capturedReport);
  }

  public void persistFatalEvent(
      @NonNull Throwable event, @NonNull Thread thread, @NonNull String sessionId, long timestamp) {
    Logger.getLogger().v("Persisting fatal event for session " + sessionId);
    EventMetadata eventMetadata = new EventMetadata(sessionId, timestamp);
    persistEvent(event, thread, EVENT_TYPE_CRASH, eventMetadata, true);
  }

  public void persistNonFatalEvent(
      @NonNull Throwable event, @NonNull Thread thread, @NonNull EventMetadata eventMetadata) {
    Logger.getLogger().v("Persisting non-fatal event for session " + eventMetadata.getSessionId());
    persistEvent(event, thread, EVENT_TYPE_LOGGED, eventMetadata, false);
  }

  /** Marks the session as having ended with an OutOfMemoryError, checked on the next launch. */
  public void persistOomMarker(@NonNull String sessionId) {
    Logger.getLogger().v("Persisting OOM marker for session " + sessionId);
    reportPersistence.persistOomMarker(sessionId);
  }

  @RequiresApi(api = Build.VERSION_CODES.R)
  public void persistRelevantAppExitInfoEvent(
      String sessionId,
      List<ApplicationExitInfo> applicationExitInfoList,
      LogFileManager logFileManagerForSession,
      UserMetadata userMetadataForSession) {

    ApplicationExitInfo relevantApplicationExitInfo =
        findRelevantApplicationExitInfo(
            sessionId,
            applicationExitInfoList,
            aei -> {
              // Get the first ANR ApplicationExitInfo that occurred within this session
              return aei.getReason() == ApplicationExitInfo.REASON_ANR;
            });

    if (relevantApplicationExitInfo == null) {
      Logger.getLogger().v("No relevant ApplicationExitInfo occurred during session: " + sessionId);
      return;
    }

    CrashlyticsReport.Session.Event event =
        dataCapture.captureAnrEventData(convertApplicationExitInfo(relevantApplicationExitInfo));

    Logger.getLogger().d("Persisting anr for session " + sessionId);
    decorateAndPersistEvent(sessionId, event, logFileManagerForSession, userMetadataForSession);
  }

  @SuppressLint("DefaultLocale")
  @RequiresApi(api = VERSION_CODES.CINNAMON_BUN)
  public void persistProfilingManagerInfo(
      File filesDir,
      String sessionId,
      LogFileManager logFileManagerForSession,
      UserMetadata userMetadataForSession,
      List<ApplicationExitInfo> applicationExitInfoList,
      boolean isHeapDumpCollectionEnabled) {
    TriggerReasonPair triggerReason = getTriggerAndReason(sessionId, applicationExitInfoList);

    if (triggerReason.trigger == ProfilingTrigger.TRIGGER_TYPE_NONE) {
      Logger.getLogger().d(String.format("No trigger present for session: %s", sessionId));
      return;
    }

    Optional<File> heapDump =
        heapDumpForSessionTime(
            filesDir, Instant.ofEpochMilli(reportPersistence.getStartTimestampMillis(sessionId)));

    if (isHeapDumpCollectionEnabled) {
      heapDump
          .map(File::getName)
          .ifPresent(
              filename -> {
                Logger.getLogger()
                    .i(
                        String.format(
                            "Queueing %s for upload for session: %s", filename, sessionId));
                resumableUploadMetadataStore.addInProgressUpload(
                    sessionId, triggerReason.trigger, filename);
              });
    }

    Logger.getLogger()
        .d(
            String.format(
                "Trigger present; %d, heap dump collection enabled? %s, heap dump generated? %s",
                triggerReason.trigger,
                (isHeapDumpCollectionEnabled ? "yes" : "no"),
                (heapDump.isPresent() ? "yes" : "no")));

    if (triggerReason.trigger == ProfilingTrigger.TRIGGER_TYPE_ANOMALY
        && triggerReason.applicationExitInfo != null) {
      CrashlyticsReport.Session.Event event =
          dataCapture.captureTriggerEventData(
              convertApplicationExitInfo(triggerReason.applicationExitInfo));
      decorateAndPersistEvent(sessionId, event, logFileManagerForSession, userMetadataForSession);
    }

    reportPersistence.persistProfilingManagerInfo(
        ProfilingManagerInfo.builder()
            .setProfilingTrigger(
                ProfilingManagerInfo.ProfilingTrigger.builder()
                    .setTrigger(triggerReason.trigger)
                    .setIsHeapDumpCollectionEnabled(isHeapDumpCollectionEnabled)
                    .setWasHeapDumpGenerated(heapDump.isPresent())
                    .build())
            .build(),
        sessionId);
  }

  public void finalizeSessionWithNativeEvent(
      @NonNull String sessionId,
      @NonNull List<NativeSessionFile> nativeSessionFiles,
      CrashlyticsReport.ApplicationExitInfo applicationExitInfo) {

    Logger.getLogger().d("SessionReportingCoordinator#finalizeSessionWithNativeEvent");

    ArrayList<FilesPayload.File> nativeFiles = new ArrayList<>();
    for (NativeSessionFile nativeSessionFile : nativeSessionFiles) {
      FilesPayload.File filePayload = nativeSessionFile.asFilePayload();
      if (filePayload != null) {
        nativeFiles.add(filePayload);
      }
    }

    reportPersistence.finalizeSessionWithNativeEvent(
        sessionId,
        FilesPayload.builder().setFiles(Collections.unmodifiableList(nativeFiles)).build(),
        applicationExitInfo);
  }

  /**
   * Creates finalized reports for all sessions besides the given session. If the given session is
   * null, all sessions will be finalized.
   */
  public void finalizeSessions(long timestamp, @Nullable String currentSessionId) {
    reportPersistence.finalizeReports(currentSessionId, timestamp);
  }

  public SortedSet<String> listSortedOpenSessionIds() {
    return reportPersistence.getOpenSessionIds();
  }

  public boolean hasReportsToSend() {
    return reportPersistence.hasFinalizedReports();
  }

  /**
   * @return the most recent finalized report that can be updated before it is sent, or null if
   *     there is none.
   */
  @Nullable
  public CrashlyticsReportWithSessionId getNewestUnsentReport() {
    return reportPersistence.loadNewestFinalizedSessionReport();
  }

  /**
   * Merges the given custom keys into, and sets the given user ID on, the finalized report of the
   * given session.
   *
   * @return whether the report was found and updated.
   */
  public boolean updateUnsentReport(
      @NonNull String sessionId, @NonNull Map<String, String> customKeys, @Nullable String userId) {
    return reportPersistence.updateFinalizedReport(sessionId, customKeys, userId);
  }

  public void removeAllReports() {
    reportPersistence.deleteAllReports();
  }

  /**
   * Send all finalized reports.
   *
   * @param reportSendCompleteExecutor executor on which to run report cleanup after each report
   *     is sent.
   */
  public Task<Void> sendReports(@NonNull Executor reportSendCompleteExecutor) {
    return sendReports(reportSendCompleteExecutor, /* sessionId= */ null);
  }

  public Task<Void> sendReports(
      @NonNull Executor reportSendCompleteExecutor, @Nullable String sessionId) {
    final List<CrashlyticsReportWithSessionId> reportsToSend =
        reportPersistence.loadFinalizedReports();
    final List<Task<Boolean>> sendTasks = new ArrayList<>();
    for (CrashlyticsReportWithSessionId reportToSend : reportsToSend) {
      if (sessionId == null || sessionId.equals(reportToSend.getSessionId())) {
        sendTasks.add(
            reportsSender
                .enqueueReport(ensureHasFid(reportToSend), sessionId != null)
                .continueWith(reportSendCompleteExecutor, this::onReportSendComplete));
      }
    }
    return Tasks.whenAll(sendTasks);
  }

  /**
   * Ensure reportToSend has a populated fid and auth token.
   *
   * <p>This is needed because it's possible to capture reports while data collection is disabled,
   * and then upload the report later by calling sendUnsentReports or enabling data collection.
   */
  private CrashlyticsReportWithSessionId ensureHasFid(CrashlyticsReportWithSessionId reportToSend) {
    // Only do the update if the fid or auth token is already missing from the report.
    if (reportToSend.getReport().getFirebaseInstallationId() == null
        || reportToSend.getReport().getFirebaseAuthenticationToken() == null) {
      // Fetch the true fid, regardless of automatic data collection since it's uploading.
      FirebaseInstallationId firebaseInstallationId = idManager.fetchTrueFid(/* validate= */ true);
      return CrashlyticsReportWithSessionId.create(
          reportToSend
              .getReport()
              .withFirebaseInstallationId(firebaseInstallationId.getFid())
              .withFirebaseAuthenticationToken(firebaseInstallationId.getAuthToken()),
          reportToSend.getSessionId(),
          reportToSend.getReportFile());
    }

    return reportToSend;
  }

  private CrashlyticsReport.Session.Event addMetaDataToEvent(
      CrashlyticsReport.Session.Event capturedEvent, Map<String, String> eventCustomKeys) {
    CrashlyticsReport.Session.Event eventWithLogsAndCustomKeys =
        addLogsCustomKeysAndEventKeysToEvent(
            capturedEvent, logFileManager, reportMetadata, eventCustomKeys);
    CrashlyticsReport.Session.Event eventWithRollouts =
        addRolloutsStateToEvent(eventWithLogsAndCustomKeys, reportMetadata);
    return eventWithRollouts;
  }

  private CrashlyticsReport.Session.Event addLogsCustomKeysAndEventKeysToEvent(
      CrashlyticsReport.Session.Event capturedEvent,
      LogFileManager logFileManager,
      UserMetadata reportMetadata,
      Map<String, String> eventKeys) {
    final CrashlyticsReport.Session.Event.Builder eventBuilder = capturedEvent.toBuilder();
    final String content = logFileManager.getLogString();

    if (content != null) {
      eventBuilder.setLog(
          CrashlyticsReport.Session.Event.Log.builder().setContent(content).build());
    } else {
      Logger.getLogger().v("No log data to include with this event.");
    }

    // TODO: Put this back once support for reports endpoint is removed.
    // logFileManager.clearLog(); // Clear log to prepare for next event.

    final List<CustomAttribute> sortedCustomAttributes =
        getSortedCustomAttributes(reportMetadata.getCustomKeys(eventKeys));
    final List<CustomAttribute> sortedInternalKeys =
        getSortedCustomAttributes(reportMetadata.getInternalKeys());

    if (!sortedCustomAttributes.isEmpty() || !sortedInternalKeys.isEmpty()) {
      eventBuilder.setApp(
          capturedEvent.getApp().toBuilder()
              .setCustomAttributes(sortedCustomAttributes)
              .setInternalKeys(sortedInternalKeys)
              .build());
    }

    return eventBuilder.build();
  }

  private CrashlyticsReport.Session.Event addLogsAndCustomKeysToEvent(
      CrashlyticsReport.Session.Event capturedEvent,
      LogFileManager logFileManager,
      UserMetadata reportMetadata) {
    return addLogsCustomKeysAndEventKeysToEvent(
        capturedEvent, logFileManager, reportMetadata, Map.of());
  }

  private CrashlyticsReport.Session.Event addRolloutsStateToEvent(
      CrashlyticsReport.Session.Event capturedEvent, UserMetadata reportMetadata) {
    List<CrashlyticsReport.Session.Event.RolloutAssignment> reportRolloutAssignments =
        reportMetadata.getRolloutsState();

    if (reportRolloutAssignments.isEmpty()) {
      return capturedEvent;
    }

    CrashlyticsReport.Session.Event.Builder eventBuilder = capturedEvent.toBuilder();
    eventBuilder.setRollouts(
        CrashlyticsReport.Session.Event.RolloutsState.builder()
            .setRolloutAssignments(reportRolloutAssignments)
            .build());
    return eventBuilder.build();
  }

  private void persistEvent(
      @NonNull Throwable event,
      @NonNull Thread thread,
      @NonNull String eventType,
      @NonNull EventMetadata eventMetadata,
      boolean isFatal) {

    final boolean isHighPriority = eventType.equals(EVENT_TYPE_CRASH);

    final CrashlyticsReport.Session.Event capturedEvent =
        dataCapture.captureEventData(
            event,
            thread,
            eventType,
            eventMetadata.getTimestamp(),
            EVENT_THREAD_IMPORTANCE,
            MAX_CHAINED_EXCEPTION_DEPTH,
            isFatal);
    CrashlyticsReport.Session.Event finallizedEvent =
        addMetaDataToEvent(capturedEvent, eventMetadata.getAdditionalCustomKeys());

    // Non-fatal, persistence write task we move to diskWriteWorker
    if (!isFatal) {
      crashlyticsWorkers.diskWrite.submit(
          () -> {
            Logger.getLogger().d("disk worker: log non-fatal event to persistence");
            reportPersistence.persistEvent(
                finallizedEvent, eventMetadata.getSessionId(), isHighPriority);
          });
      return;
    }

    reportPersistence.persistEvent(finallizedEvent, eventMetadata.getSessionId(), isHighPriority);
  }

  private void decorateAndPersistEvent(
      String sessionId,
      CrashlyticsReport.Session.Event event,
      LogFileManager logFileManagerForSession,
      UserMetadata userMetadataForSession) {
    CrashlyticsReport.Session.Event eventWithLogsAndCustomKeys =
        addLogsAndCustomKeysToEvent(event, logFileManagerForSession, userMetadataForSession);

    CrashlyticsReport.Session.Event eventWithRolloutsState =
        addRolloutsStateToEvent(eventWithLogsAndCustomKeys, userMetadataForSession);

    reportPersistence.persistEvent(eventWithRolloutsState, sessionId, true);
  }

  private boolean onReportSendComplete(@NonNull Task<CrashlyticsReportWithSessionId> task) {
    if (task.isSuccessful()) {
      CrashlyticsReportWithSessionId report = task.getResult();
      Logger.getLogger()
          .d("Crashlytics report successfully enqueued to DataTransport: " + report.getSessionId());
      File reportFile = report.getReportFile();
      if (reportFile.delete()) {
        Logger.getLogger().d("Deleted report file: " + reportFile.getPath());
      } else {
        Logger.getLogger().w("Crashlytics could not delete report file: " + reportFile.getPath());
      }
      return true;
    }
    Logger.getLogger()
        .w("Crashlytics report could not be enqueued to DataTransport", task.getException());
    return false;
  }

  @NonNull
  private static List<CustomAttribute> getSortedCustomAttributes(
      @NonNull Map<String, String> attributes) {
    ArrayList<CustomAttribute> attributesList = new ArrayList<>();
    attributesList.ensureCapacity(attributes.size());
    for (Map.Entry<String, String> entry : attributes.entrySet()) {
      attributesList.add(
          CustomAttribute.builder().setKey(entry.getKey()).setValue(entry.getValue()).build());
    }

    // Sort by key
    Collections.sort(
        attributesList,
        (CustomAttribute attr1, CustomAttribute attr2) -> attr1.getKey().compareTo(attr2.getKey()));

    return Collections.unmodifiableList(attributesList);
  }

  @RequiresApi(api = Build.VERSION_CODES.R)
  private static CrashlyticsReport.ApplicationExitInfo convertApplicationExitInfo(
      ApplicationExitInfo applicationExitInfo) {
    String traceFile = null;
    try {
      InputStream traceInputStream = applicationExitInfo.getTraceInputStream();
      if (traceInputStream != null) {
        traceFile = convertInputStreamToString(traceInputStream);
      }
    } catch (IOException e) {
      Logger.getLogger()
          .w(
              "Could not get input trace in application exit info: "
                  + applicationExitInfo.toString()
                  + " Error: "
                  + e);
    }

    return CrashlyticsReport.ApplicationExitInfo.builder()
        .setImportance(applicationExitInfo.getImportance())
        .setProcessName(applicationExitInfo.getProcessName())
        .setReasonCode(applicationExitInfo.getReason())
        .setTimestamp(applicationExitInfo.getTimestamp())
        .setPid(applicationExitInfo.getPid())
        .setPss(applicationExitInfo.getPss())
        .setRss(applicationExitInfo.getRss())
        .setTraceFile(traceFile)
        .build();
  }

  @VisibleForTesting
  public static String convertInputStreamToString(InputStream inputStream) throws IOException {
    try (BufferedInputStream bufferedInputStream = new BufferedInputStream(inputStream);
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream()) {
      byte[] bytes = new byte[DEFAULT_BUFFER_SIZE];
      int length;
      while ((length = bufferedInputStream.read(bytes)) != -1) {
        byteArrayOutputStream.write(bytes, 0, length);
      }
      return byteArrayOutputStream.toString(StandardCharsets.UTF_8.name());
    }
  }

  /**
   * Finds the first ANR ApplicationExitInfo within the session.
   */
  @RequiresApi(api = Build.VERSION_CODES.R)
  private @Nullable ApplicationExitInfo findRelevantApplicationExitInfo(
      String sessionId,
      List<ApplicationExitInfo> applicationExitInfoList,
      Predicate<ApplicationExitInfo> predicate) {
    long sessionStartTime = reportPersistence.getStartTimestampMillis(sessionId);

    // The order of ApplicationExitInfos is latest first.
    // Java For-each preserves the order.
    for (ApplicationExitInfo applicationExitInfo : applicationExitInfoList) {
      // ApplicationExitInfo did not occur during the session.
      if (applicationExitInfo.getTimestamp() >= sessionStartTime
          && predicate.test(applicationExitInfo)) {
        return applicationExitInfo;
      }
    }

    return null;
  }

  @RequiresApi(api = VERSION_CODES.CINNAMON_BUN)
  TriggerReasonPair getTriggerAndReason(
      String sessionId, List<ApplicationExitInfo> applicationExitInfoList) {
    if (isOom(sessionId)) {
      return new TriggerReasonPair(ProfilingTrigger.TRIGGER_TYPE_OOM, null);
    }

    ApplicationExitInfo applicationExitInfo;
    if ((applicationExitInfo = isMemoryLimiterKill(sessionId, applicationExitInfoList)) != null) {
      return new TriggerReasonPair(ProfilingTrigger.TRIGGER_TYPE_ANOMALY, applicationExitInfo);
    }

    return new TriggerReasonPair(ProfilingTrigger.TRIGGER_TYPE_NONE, null);
  }

  @RequiresApi(api = VERSION_CODES.CINNAMON_BUN)
  @VisibleForTesting
  boolean isOom(String sessionId) {
    return reportPersistence.hasOomMarker(sessionId);
  }

  @RequiresApi(api = VERSION_CODES.CINNAMON_BUN)
  ApplicationExitInfo isMemoryLimiterKill(
      String sessionId, List<ApplicationExitInfo> applicationExitInfoList) {
    return findRelevantApplicationExitInfo(
        sessionId,
        applicationExitInfoList,
        aei -> {
          @SuppressLint("WrongConstant")
          boolean viaMemoryLimiter =
              Build.VERSION.SDK_INT_FULL >= VERSION_CODES_FULL.CINNAMON_BUN_2
                  && aei.getReason() == ApplicationExitInfo.REASON_MEMORY_LIMITER;

          boolean viaOther =
              aei.getReason() == ApplicationExitInfo.REASON_OTHER
                  && aei.getDescription() != null
                  && aei.getDescription().contains("MemoryLimiter:AnonSwap");

          return viaOther || viaMemoryLimiter;
        });
  }

  @RequiresApi(api = VERSION_CODES.CINNAMON_BUN)
  @VisibleForTesting
  static boolean wasHeapDumpGeneratedViaFile(File filesDir, Instant sessionStartTime) {
    return heapDumpForSessionTime(filesDir, sessionStartTime).isPresent();
  }

  @RequiresApi(api = VERSION_CODES.CINNAMON_BUN)
  static Optional<File> heapDumpForSessionTime(File filesDir, Instant sessionStartTime) {
    File heapDumpRoot = new File(filesDir, "profiling");
    if (!heapDumpRoot.exists() || !heapDumpRoot.isDirectory()) {
      Logger.getLogger().d("Directory profiling/ doesn't exit");
      return Optional.empty();
    }

    File[] heapDumps = heapDumpRoot.listFiles((dir, name) -> isProfilingTriggerHeapdump(name));

    if (heapDumps == null || heapDumps.length == 0) {
      Logger.getLogger().d("No heap dumps present");
      return Optional.empty();
    }

    return Arrays.stream(heapDumps)
        // There is no way to filter dumps per process (this is relevant only to multi process
        // Android apps)
        .filter(
            heapDump -> {
              Instant lastModifiedTime = Instant.ofEpochMilli(heapDump.lastModified());

              Logger.getLogger()
                  .d(
                      "Perfetto file [lmt="
                          + lastModifiedTime
                          + ", sst="
                          + sessionStartTime
                          + "] "
                          + heapDump.getName());

              return !lastModifiedTime.isBefore(sessionStartTime);
            })
        .findFirst();
  }

  @RequiresApi(api = VERSION_CODES.CINNAMON_BUN)
  @VisibleForTesting
  static boolean isProfilingTriggerHeapdump(String filename) {
    boolean isHeapdump =
        filename.toLowerCase().endsWith(".hprof")
            || filename.toLowerCase().contains(".perfetto-java-heap-dump");

    // On API 37.2, the filename will contain the trigger - this is used to differentiate OOM and
    // memory limiter heap dumps from ones that were requested manually. On API 37, this
    // differentiation  is not possible.
    if (android.os.Build.VERSION.SDK_INT_FULL >= VERSION_CODES_FULL.CINNAMON_BUN_2) {
      return isHeapdump && filename.contains("profile_trigger-");
    }

    return isHeapdump;
  }

  private static class TriggerReasonPair {
    public final int trigger;
    @Nullable public final ApplicationExitInfo applicationExitInfo;

    public TriggerReasonPair(int trigger, @Nullable ApplicationExitInfo applicationExitInfo) {
      this.trigger = trigger;
      this.applicationExitInfo = applicationExitInfo;
    }
  }
}
