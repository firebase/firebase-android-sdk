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

package com.google.firebase.inappmessaging;

import static com.google.common.truth.Truth.assertThat;
import static com.google.firebase.inappmessaging.CommonTypesProto.Trigger.ON_FOREGROUND;
import static com.google.firebase.inappmessaging.testutil.TestData.BANNER_MESSAGE_MODEL;
import static com.google.firebase.inappmessaging.testutil.TestData.CAMPAIGN_ID_STRING;
import static com.google.firebase.inappmessaging.testutil.TestData.CAMPAIGN_NAME_STRING;
import static io.reactivex.BackpressureStrategy.BUFFER;
import static io.reactivex.schedulers.Schedulers.trampoline;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import android.app.Application;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.test.core.app.ApplicationProvider;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.concurrent.TestOnlyExecutors;
import com.google.firebase.inappmessaging.CommonTypesProto.Event;
import com.google.firebase.inappmessaging.CommonTypesProto.Priority;
import com.google.firebase.inappmessaging.CommonTypesProto.TriggeringCondition;
import com.google.firebase.inappmessaging.MessagesProto.Content;
import com.google.firebase.inappmessaging.internal.CampaignCacheClient;
import com.google.firebase.inappmessaging.internal.DataCollectionHelper;
import com.google.firebase.inappmessaging.internal.DeveloperListenerManager;
import com.google.firebase.inappmessaging.internal.DisplayCallbacksFactory;
import com.google.firebase.inappmessaging.internal.InAppMessageStreamManager;
import com.google.firebase.inappmessaging.internal.InstallationIdResult;
import com.google.firebase.inappmessaging.internal.Logging;
import com.google.firebase.inappmessaging.internal.ProgramaticContextualTriggers;
import com.google.firebase.inappmessaging.internal.RateLimiterClient;
import com.google.firebase.inappmessaging.internal.Schedulers;
import com.google.firebase.inappmessaging.model.TriggeredInAppMessage;
import com.google.firebase.installations.FirebaseInstallationsApi;
import com.google.firebase.installations.InstallationTokenResult;
import com.google.internal.firebase.inappmessaging.v1.CampaignProto.ThickContent;
import com.google.internal.firebase.inappmessaging.v1.CampaignProto.VanillaCampaignPayload;
import com.google.internal.firebase.inappmessaging.v1.sdkserving.FetchEligibleCampaignsResponse;
import io.reactivex.Flowable;
import io.reactivex.FlowableEmitter;
import io.reactivex.Maybe;
import io.reactivex.plugins.RxJavaPlugins;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.MockitoAnnotations;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public class FirebaseInAppMessagingTest {
  private static final long PAST = 1000000;
  private static final long NOW = PAST + 100000;
  private static final long FUTURE = NOW + 1000000;
  private static final String INSTALLATION_ID = "instance_id";
  private static final String INSTALLATION_TOKEN = "instance_token";
  private static final String CAMPAIGN_ID2 = "campaign_id2";
  private static final String CAMPAIGN_NAME2 = "campaign_name2";
  private static final String ANALYTICS_EVENT_NAME = "event1";

  private static final TriggeringCondition.Builder onAnalyticsEvent =
      TriggeringCondition.newBuilder().setEvent(Event.newBuilder().setName(ANALYTICS_EVENT_NAME));
  private static final TriggeringCondition onForeground =
      TriggeringCondition.newBuilder().setFiamTrigger(ON_FOREGROUND).build();

  private static final Priority PRIORITY_TWO = Priority.newBuilder().setValue(2).build();
  private static final VanillaCampaignPayload.Builder vanillaCampaign1 =
      VanillaCampaignPayload.newBuilder()
          .setCampaignId(CAMPAIGN_ID_STRING)
          .setCampaignName(CAMPAIGN_NAME_STRING)
          .setCampaignStartTimeMillis(PAST)
          .setCampaignEndTimeMillis(FUTURE);
  private static final VanillaCampaignPayload.Builder vanillaCampaign2 =
      VanillaCampaignPayload.newBuilder()
          .setCampaignId(CAMPAIGN_ID2)
          .setCampaignName(CAMPAIGN_NAME2)
          .setCampaignStartTimeMillis(PAST)
          .setCampaignEndTimeMillis(FUTURE);
  private static final ThickContent.Builder FOREGROUND_THICK_CONTENT_BUILDER =
      ThickContent.newBuilder()
          .setPriority(PRIORITY_TWO)
          .addTriggeringConditions(onForeground)
          .setVanillaPayload(vanillaCampaign1)
          .setContent(
              Content.newBuilder().setBanner(MessagesProto.BannerMessage.getDefaultInstance()));
  private static final ThickContent.Builder ANALYTICS_EVENT_THICK_CONTENT_BUILDER =
      ThickContent.newBuilder()
          .setPriority(PRIORITY_TWO)
          .addTriggeringConditions(onAnalyticsEvent)
          .setVanillaPayload(vanillaCampaign2)
          .setContent(Content.getDefaultInstance());

  private static final FetchEligibleCampaignsResponse.Builder campaignsResponseBuilder =
      FetchEligibleCampaignsResponse.newBuilder()
          .setExpirationEpochTimestampMillis(FUTURE)
          .addMessages(FOREGROUND_THICK_CONTENT_BUILDER)
          .addMessages(ANALYTICS_EVENT_THICK_CONTENT_BUILDER);
  private static final FetchEligibleCampaignsResponse campaignsResponse =
      campaignsResponseBuilder.build();

  private static final InstallationTokenResult INSTALLATION_TOKEN_RESULT =
      new InstallationTokenResult() {
        @NonNull
        @Override
        public String getToken() {
          return INSTALLATION_ID;
        }

        @Override
        public long getTokenExpirationTimestamp() {
          return 0;
        }

        @Override
        public long getTokenCreationTimestamp() {
          return 0;
        }

        @Override
        public Builder toBuilder() {
          return null;
        }
      };
  private static final InstallationIdResult FID_RESULT =
      InstallationIdResult.create(INSTALLATION_ID, INSTALLATION_TOKEN_RESULT);

  @Mock private FirebaseInstallationsApi firebaseInstallations;
  @Mock private Schedulers schedulers;
  @Mock private InAppMessageStreamManager inAppMessageStreamManager;
  @Mock private FirebaseInAppMessagingDisplay firebaseInAppMessagingDisplay;
  @Mock private DataCollectionHelper dataCollectionHelper;
  @Mock private DisplayCallbacksFactory displayCallbacksFactory;
  @Mock private FirebaseInAppMessagingDisplayCallbacks displayCallbacks;
  @Mock private ProgramaticContextualTriggers programaticContextualTriggers;

  DeveloperListenerManager developerListenerManager =
      Mockito.spy(new DeveloperListenerManager(TestOnlyExecutors.background()));

  FirebaseApp firebaseApp1;
  FirebaseOptions options;

  private Application application;

  @Mock private RateLimiterClient rateLimiterClient;
  @Mock private CampaignCacheClient campaignCacheClient;
  private FirebaseInAppMessaging firebaseInAppMessaging;
  private FlowableEmitter<TriggeredInAppMessage> emitter;
  private final Flowable<TriggeredInAppMessage> fiamStream =
      Flowable.create(e -> emitter = e, BUFFER);

  @Before
  public void setup() {
    MockitoAnnotations.initMocks(this);

    application = ApplicationProvider.getApplicationContext();

    options =
        new FirebaseOptions.Builder()
            .setGcmSenderId("project_number")
            .setApplicationId("app-id")
            .setApiKey("apiKey")
            .setProjectId("fiam-integration-test")
            .build();

    firebaseApp1 = mock(FirebaseApp.class);

    when(firebaseApp1.getName()).thenReturn("app1");
    when(firebaseApp1.getOptions()).thenReturn(options);
    when(firebaseApp1.getApplicationContext()).thenReturn(application);

    when(schedulers.mainThread()).thenReturn(trampoline());
    when(schedulers.io()).thenReturn(trampoline());
    when(schedulers.computation()).thenReturn(trampoline());

    when(inAppMessageStreamManager.createFirebaseInAppMessageStream()).thenReturn(fiamStream);

    when(campaignCacheClient.get()).thenReturn(Maybe.just(campaignsResponse));

    when(firebaseInstallations.getId()).thenReturn(Tasks.forResult(INSTALLATION_ID));
    when(firebaseInstallations.getToken(false))
        .thenReturn(Tasks.forResult(INSTALLATION_TOKEN_RESULT));

    when(dataCollectionHelper.isAutomaticDataCollectionEnabled()).thenReturn(true);

    when(displayCallbacksFactory.generateDisplayCallback(
            BANNER_MESSAGE_MODEL, ANALYTICS_EVENT_NAME))
        .thenReturn(displayCallbacks);

    firebaseInAppMessaging =
        new FirebaseInAppMessaging(
            inAppMessageStreamManager,
            programaticContextualTriggers,
            dataCollectionHelper,
            firebaseInstallations,
            displayCallbacksFactory,
            developerListenerManager,
            TestOnlyExecutors.lite());

    developerListenerManager.removeAllListeners();
  }

  @Test
  public void setDisplayComponent_setsComponent() {
    when(dataCollectionHelper.isAutomaticDataCollectionEnabled()).thenReturn(true);
    when(displayCallbacksFactory.generateDisplayCallback(
            BANNER_MESSAGE_MODEL, ON_FOREGROUND.name()))
        .thenReturn(displayCallbacks);

    firebaseInAppMessaging.setMessageDisplayComponent(firebaseInAppMessagingDisplay);
    emitter.onNext(new TriggeredInAppMessage(BANNER_MESSAGE_MODEL, ON_FOREGROUND.name()));

    verify(firebaseInAppMessagingDisplay).displayMessage(BANNER_MESSAGE_MODEL, displayCallbacks);
  }

  @Test
  public void clearDisplayListener_removesListener() {
    when(dataCollectionHelper.isAutomaticDataCollectionEnabled()).thenReturn(true);
    firebaseInAppMessaging.setMessageDisplayComponent(firebaseInAppMessagingDisplay);
    firebaseInAppMessaging.clearDisplayListener();
    emitter.onNext(new TriggeredInAppMessage(BANNER_MESSAGE_MODEL, ON_FOREGROUND.name()));

    verify(firebaseInAppMessagingDisplay, times(0))
        .displayMessage(
            BANNER_MESSAGE_MODEL,
            displayCallbacksFactory.generateDisplayCallback(
                BANNER_MESSAGE_MODEL, ON_FOREGROUND.name()));
  }

  @Test
  public void streamError_isLoggedInsteadOfCrashing() {
    String errorMessage = "Banner model must have a background color";
    List<Throwable> unhandledErrors = new ArrayList<>();
    // Without an error consumer, RxJava reports OnErrorNotImplementedException here, which crashes
    // the app.
    RxJavaPlugins.setErrorHandler(unhandledErrors::add);
    try {
      emitter.onError(new IllegalArgumentException(errorMessage));
    } finally {
      RxJavaPlugins.reset();
    }

    assertThat(unhandledErrors).isEmpty();
    assertThat(
            ShadowLog.getLogsForTag(Logging.TAG).stream()
                .anyMatch(log -> log.type == Log.ERROR && log.msg.contains(errorMessage)))
        .isTrue();
  }

  @Test
  public void automaticDataCollectionEnabling_enablesInDataCollectionHelper() {
    firebaseInAppMessaging.setAutomaticDataCollectionEnabled(Boolean.TRUE);
    verify(dataCollectionHelper).setAutomaticDataCollectionEnabled(Boolean.TRUE);
    assertThat(firebaseInAppMessaging.isAutomaticDataCollectionEnabled()).isTrue();
  }

  @Test
  public void automaticDataCollectionDisabling_disablesInDataCollectionHelper() {
    firebaseInAppMessaging.setAutomaticDataCollectionEnabled(Boolean.FALSE);
    verify(dataCollectionHelper).setAutomaticDataCollectionEnabled(Boolean.FALSE);
    assertThat(firebaseInAppMessaging.isAutomaticDataCollectionEnabled()).isTrue();
  }

  @Test
  public void automaticDataCollectionDisabling_clearsInDataCollectionHelper() {
    firebaseInAppMessaging.setAutomaticDataCollectionEnabled(null);
    verify(dataCollectionHelper).setAutomaticDataCollectionEnabled(null);
  }

  @Test
  public void constructor_whenDataCollectionEnabled_logsInstallationId() {
    clearInvocations(firebaseInstallations);

    FirebaseInAppMessaging unused = createFirebaseInAppMessagingWithDirectExecutor();

    verify(firebaseInstallations).getId();
    assertThat(
            ShadowLog.getLogsForTag(Logging.TAG).stream()
                .anyMatch(
                    log ->
                        log.msg.equals(
                            "Starting InAppMessaging runtime with Installation ID "
                                + INSTALLATION_ID)))
        .isTrue();
  }

  @Test
  public void constructor_whenDataCollectionDisabled_doesNotRequestInstallationId() {
    when(dataCollectionHelper.isAutomaticDataCollectionEnabled()).thenReturn(false);
    clearInvocations(firebaseInstallations);

    FirebaseInAppMessaging unused = createFirebaseInAppMessagingWithDirectExecutor();

    verifyNoInteractions(firebaseInstallations);
    assertThat(
            ShadowLog.getLogsForTag(Logging.TAG).stream()
                .anyMatch(log -> log.msg.contains("automatic data collection disabled")))
        .isTrue();
  }

  @Test
  public void messagesSuppressed_isFalseOnInitialization() {
    assertThat(firebaseInAppMessaging.areMessagesSuppressed()).isFalse();
  }

  @Test
  public void messagesSuppressed_isTrueWhenUpdated() {
    firebaseInAppMessaging.setMessagesSuppressed(true);
    assertThat(firebaseInAppMessaging.areMessagesSuppressed()).isTrue();
    firebaseInAppMessaging.setMessagesSuppressed(false);
    assertThat(firebaseInAppMessaging.areMessagesSuppressed()).isFalse();
  }

  @Test
  public void addClickListener_forwardsEventListenerRequestsToDeveloperListenerManager() {
    firebaseInAppMessaging.addClickListener((inAppMessage, action) -> {});
    verify(developerListenerManager, times(1)).addClickListener(any());
  }

  @Test
  public void addDismissListener_forwardsEventListenerRequestsToDeveloperListenerManager() {
    firebaseInAppMessaging.addDismissListener(inAppMessage -> {});
    verify(developerListenerManager, times(1)).addDismissListener(any());
  }

  @Test
  public void addImpressionListener_forwardsEventListenerRequestsToDeveloperListenerManager() {
    firebaseInAppMessaging.addImpressionListener(inAppMessage -> {});
    verify(developerListenerManager, times(1)).addImpressionListener(any());
  }

  @Test
  public void addDisplayErrorListener_forwardsEventListenerRequestsToDeveloperListenerManager() {
    firebaseInAppMessaging.addDisplayErrorListener((inAppMessage, error) -> {});
    verify(developerListenerManager, times(1)).addDisplayErrorListener(any());
  }

  @Test
  public void addRemoveListeners_WorksAsExpected() {
    FirebaseInAppMessagingClickListener clickListener = (inAppMessage, action) -> {};
    FirebaseInAppMessagingDismissListener dismissListener = inAppMessage -> {};
    FirebaseInAppMessagingImpressionListener impressionListener = inAppMessage -> {};
    FirebaseInAppMessagingDisplayErrorListener displayErrorListener = (inAppMessage, error) -> {};

    verifyListenerPresenceAndListenersCountMatch(null, false, 0);

    firebaseInAppMessaging.addClickListener(clickListener);
    verifyListenerPresenceAndListenersCountMatch(clickListener, true, 1);

    firebaseInAppMessaging.addDismissListener(dismissListener);
    verifyListenerPresenceAndListenersCountMatch(dismissListener, true, 2);

    firebaseInAppMessaging.addImpressionListener(impressionListener);
    verifyListenerPresenceAndListenersCountMatch(impressionListener, true, 3);

    firebaseInAppMessaging.addDisplayErrorListener(displayErrorListener);
    verifyListenerPresenceAndListenersCountMatch(displayErrorListener, true, 4);

    firebaseInAppMessaging.removeClickListener(clickListener);
    verifyListenerPresenceAndListenersCountMatch(clickListener, false, 3);

    firebaseInAppMessaging.removeDismissListener(dismissListener);
    verifyListenerPresenceAndListenersCountMatch(dismissListener, false, 2);

    firebaseInAppMessaging.removeImpressionListener(impressionListener);
    verifyListenerPresenceAndListenersCountMatch(impressionListener, false, 1);

    firebaseInAppMessaging.removeDisplayErrorListener(displayErrorListener);
    verifyListenerPresenceAndListenersCountMatch(displayErrorListener, false, 0);

    verifyListenerPresenceAndListenersCountMatch(null, false, 0);
  }

  @Test
  public void addRemoveAllListeners_WorksAsExpected() {
    FirebaseInAppMessagingClickListener clickListener = (inAppMessage, action) -> {};
    FirebaseInAppMessagingDismissListener dismissListener = inAppMessage -> {};
    FirebaseInAppMessagingImpressionListener impressionListener = inAppMessage -> {};
    FirebaseInAppMessagingDisplayErrorListener displayErrorListener = (inAppMessage, error) -> {};

    verifyListenerPresenceAndListenersCountMatch(null, false, 0);

    firebaseInAppMessaging.addClickListener(clickListener);
    firebaseInAppMessaging.addDismissListener(dismissListener);
    firebaseInAppMessaging.addImpressionListener(impressionListener);
    firebaseInAppMessaging.addDisplayErrorListener(displayErrorListener);

    verifyListenerPresenceAndListenersCountMatch(null, false, 4);

    firebaseInAppMessaging.removeAllListeners();

    verifyListenerPresenceAndListenersCountMatch(null, false, 0);
  }

  /**
   * Verifies the presence of the provided listener in the set of listeners inside
   * DeveloperListenerManager.
   *
   * @param listener the listener object or null. If null, only count verification will be done.
   * @param shouldPresent should be present or absent.
   * @param listenersCount the number of listeners that should be present.
   */
  private void verifyListenerPresenceAndListenersCountMatch(
      @Nullable Object listener, boolean shouldPresent, int listenersCount) {
    Map listeners = developerListenerManager.getAllListeners();

    if (listener != null) {
      assertThat(listeners.containsKey(listener)).isEqualTo(shouldPresent);
    }

    assertThat(listeners.keySet().size()).isEqualTo(listenersCount);
  }

  /**
   * Creates an instance that runs its listeners on the calling thread, so tests can check what the
   * constructor logs.
   */
  private FirebaseInAppMessaging createFirebaseInAppMessagingWithDirectExecutor() {
    return new FirebaseInAppMessaging(
        inAppMessageStreamManager,
        programaticContextualTriggers,
        dataCollectionHelper,
        firebaseInstallations,
        displayCallbacksFactory,
        developerListenerManager,
        Runnable::run);
  }
}
