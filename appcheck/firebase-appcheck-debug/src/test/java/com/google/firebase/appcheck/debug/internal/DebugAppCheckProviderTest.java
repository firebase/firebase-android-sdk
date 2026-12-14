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

package com.google.firebase.appcheck.debug.internal;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import androidx.test.core.app.ApplicationProvider;
import com.google.android.gms.tasks.Task;
import com.google.common.util.concurrent.MoreExecutors;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseException;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.appcheck.AppCheckToken;
import com.google.firebase.appcheck.FirebaseAppCheck;
import com.google.firebase.appcheck.debug.InternalDebugSecretProvider;
import com.google.firebase.appcheck.debug.R;
import com.google.firebase.appcheck.internal.AppCheckTokenResponse;
import com.google.firebase.appcheck.internal.DefaultAppCheckToken;
import com.google.firebase.appcheck.internal.DefaultFirebaseAppCheck;
import com.google.firebase.appcheck.internal.NetworkClient;
import com.google.firebase.appcheck.internal.RetryManager;
import com.google.firebase.appcheck.internal.util.Logger;
import com.google.firebase.concurrent.TestOnlyExecutors;
import com.google.firebase.inject.Provider;
import java.io.IOException;
import java.util.concurrent.Executor;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowLog;

/** Tests for {@link DebugAppCheckProvider}. */
@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class DebugAppCheckProviderTest {

  private static final String DEBUG_SECRET = "debugSecret";
  private static final String APP_CHECK_TOKEN = "appCheckToken";
  private static final String TIME_TO_LIVE = "3600s";
  private static final String API_KEY = "apiKey";
  private static final String APP_ID = "appId";
  private static final String PROJECT_ID = "projectId";
  private static final String PERSISTENCE_KEY = "persistenceKey";
  private static final FirebaseOptions FIREBASE_OPTIONS =
      new FirebaseOptions.Builder()
          .setApiKey(API_KEY)
          .setApplicationId(APP_ID)
          .setProjectId(PROJECT_ID)
          .build();

  @Mock FirebaseApp mockFirebaseApp;
  @Mock NetworkClient mockNetworkClient;
  @Mock RetryManager mockRetryManager;
  @Mock AppCheckTokenResponse mockAppCheckTokenResponse;
  @Captor ArgumentCaptor<byte[]> requestBytesCaptor;

  private StorageHelper storageHelper;
  private SharedPreferences sharedPreferences;
  // TODO(b/258273630): Use TestOnlyExecutors instead of MoreExecutors.directExecutor().
  private Executor liteExecutor = MoreExecutors.directExecutor();
  private Executor backgroundExecutor = MoreExecutors.directExecutor();
  private Executor blockingExecutor = MoreExecutors.directExecutor();

  @Before
  public void setup() {
    MockitoAnnotations.initMocks(this);

    when(mockFirebaseApp.getApplicationContext())
        .thenReturn(ApplicationProvider.getApplicationContext());
    when(mockFirebaseApp.getPersistenceKey()).thenReturn(PERSISTENCE_KEY);
    when(mockFirebaseApp.getOptions()).thenReturn(FIREBASE_OPTIONS);
    when(mockFirebaseApp.get(FirebaseAppCheck.class))
        .thenReturn(mock(DefaultFirebaseAppCheck.class, Answers.RETURNS_MOCKS));

    storageHelper = new StorageHelper(ApplicationProvider.getApplicationContext(), PERSISTENCE_KEY);
  }

  @After
  public void tearDown() {
    sharedPreferences =
        ApplicationProvider.getApplicationContext()
            .getSharedPreferences(
                String.format(StorageHelper.PREFS_TEMPLATE, PERSISTENCE_KEY), Context.MODE_PRIVATE);
    sharedPreferences.edit().clear().commit();
  }

  @Test
  public void testPublicConstructor_nullFirebaseApp_expectThrows() {
    assertThrows(
        NullPointerException.class,
        () -> {
          new DebugAppCheckProvider(
              null,
              null,
              TestOnlyExecutors.lite(),
              TestOnlyExecutors.background(),
              TestOnlyExecutors.blocking());
        });
  }

  @Test
  public void testPublicConstructor_logsDebugSecret() {
    ShadowLog.clear();
    Provider<InternalDebugSecretProvider> debugSecretProvider = () -> null;
    new DebugAppCheckProvider(
        mockFirebaseApp, debugSecretProvider, liteExecutor, backgroundExecutor, blockingExecutor);

    String debugSecret = storageHelper.retrieveDebugSecret();
    assertThat(debugSecret).isNotNull();

    boolean foundLog =
        ShadowLog.getLogsForTag(DebugAppCheckProvider.class.getName()).stream()
            .anyMatch(
                log ->
                    log.msg.equals(
                        String.format(
                            "Firebase App Check debug token: %s%n%n"
                                + "To use this token for app debugging, register it with your project.%n%n"
                                + "You can do so in the Firebase Console: %n"
                                + "%s%n%n"
                                + "Or using the Firebase CLI: %n"
                                + "firebase appcheck:debugtokens:create %s --project %s --app %s%n%n"
                                + "Note: To keep your project secure, please revoke and delete this token using the %n"
                                + "Firebase Console or the CLI (`firebase appcheck:debugtokens:delete`) when you finish debugging.%n%n"
                                + "Warning: This debug token is a secret and should not be shared or uploaded to source code.%n%n"
                                + "Debug Token Guide: https://firebase.google.com/docs/app-check/ios/debug-provider%n"
                                + "Firebase CLI install instructions: https://firebase.google.com/docs/cli",
                            debugSecret,
                            String.format(
                                "https://console.firebase.google.com/project/%s/appcheck/apps?selectedAppId=%s",
                                PROJECT_ID, APP_ID),
                            debugSecret,
                            PROJECT_ID,
                            APP_ID)));
    assertThat(foundLog).isTrue();
  }

  @Test
  public void testPublicConstructor_customDebugSecretProvider_logsDebugSecret() {
    ShadowLog.clear();
    Provider<InternalDebugSecretProvider> debugSecretProvider = () -> () -> DEBUG_SECRET;
    new DebugAppCheckProvider(
        mockFirebaseApp, debugSecretProvider, liteExecutor, backgroundExecutor, blockingExecutor);

    boolean foundLog =
        ShadowLog.getLogsForTag(DebugAppCheckProvider.class.getName()).stream()
            .anyMatch(
                log ->
                    log.msg.equals(
                        String.format(
                            "Firebase App Check debug token: %s%n%n"
                                + "To use this token for app debugging, register it with your project.%n%n"
                                + "You can do so in the Firebase Console: %n"
                                + "%s%n%n"
                                + "Or using the Firebase CLI: %n"
                                + "firebase appcheck:debugtokens:create %s --project %s --app %s%n%n"
                                + "Note: To keep your project secure, please revoke and delete this token using the %n"
                                + "Firebase Console or the CLI (`firebase appcheck:debugtokens:delete`) when you finish debugging.%n%n"
                                + "Warning: This debug token is a secret and should not be shared or uploaded to source code.%n%n"
                                + "Debug Token Guide: https://firebase.google.com/docs/app-check/ios/debug-provider%n"
                                + "Firebase CLI install instructions: https://firebase.google.com/docs/cli",
                            DEBUG_SECRET,
                            String.format(
                                "https://console.firebase.google.com/project/%s/appcheck/apps?selectedAppId=%s",
                                PROJECT_ID, APP_ID),
                            DEBUG_SECRET,
                            PROJECT_ID,
                            APP_ID)));
    assertThat(foundLog).isTrue();
  }

  @Test
  public void testDetermineDebugSecret_noStoredSecret_createsNewSecret() {
    // Sanity check
    assertThat(storageHelper.retrieveDebugSecret()).isNull();

    Task<String> debugSecretTask =
        DebugAppCheckProvider.determineDebugSecret(mockFirebaseApp, backgroundExecutor);
    assertThat(storageHelper.retrieveDebugSecret()).isNotNull();
    assertThat(storageHelper.retrieveDebugSecret()).isEqualTo(debugSecretTask.getResult());
  }

  @Test
  public void testDetermineDebugSecret_storedSecret_usesExistingSecret() {
    ShadowLog.clear();
    storageHelper.saveDebugSecret(DEBUG_SECRET);

    Task<String> debugSecretTask =
        DebugAppCheckProvider.determineDebugSecret(mockFirebaseApp, backgroundExecutor);
    assertThat(debugSecretTask.getResult()).isEqualTo(DEBUG_SECRET);
    assertThat(storageHelper.retrieveDebugSecret()).isEqualTo(DEBUG_SECRET);
    assertThat(hasLogMessage("Debug token loaded from SharedPreferences.")).isTrue();
  }

  @Test
  public void testDetermineDebugSecret_providerTakesPriorityOverResourceAndStorage() {
    ShadowLog.clear();
    String providerSecret = "providerDebugSecret";
    String resourceSecret = "resourceDebugSecret";
    storageHelper.saveDebugSecret(DEBUG_SECRET);
    configureMockResourceToken(resourceSecret, /* isDebuggable= */ true);
    Provider<InternalDebugSecretProvider> debugSecretProvider = () -> () -> providerSecret;

    Task<String> debugSecretTask =
        DebugAppCheckProvider.determineDebugSecret(
            mockFirebaseApp, debugSecretProvider, backgroundExecutor);

    assertThat(debugSecretTask.getResult()).isEqualTo(providerSecret);
    assertThat(storageHelper.retrieveDebugSecret()).isEqualTo(DEBUG_SECRET);
    assertThat(hasLogMessage("Debug token loaded from InternalDebugSecretProvider.")).isTrue();
  }

  @Test
  public void testDetermineDebugSecret_resourceTokenInDebuggableBuild_takesPriorityOverStorage() {
    ShadowLog.clear();
    String resourceSecret = "resourceDebugSecret";
    storageHelper.saveDebugSecret(DEBUG_SECRET);
    configureMockResourceToken(resourceSecret, /* isDebuggable= */ true);

    Task<String> debugSecretTask =
        DebugAppCheckProvider.determineDebugSecret(mockFirebaseApp, backgroundExecutor);

    assertThat(debugSecretTask.getResult()).isEqualTo(resourceSecret);
    assertThat(storageHelper.retrieveDebugSecret()).isEqualTo(DEBUG_SECRET);
    assertThat(hasLogMessage("Debug token loaded from R.string.firebase_app_check_debug_token."))
        .isTrue();
  }

  @Test
  public void
      testDetermineDebugSecret_resourceTokenInReleaseBuild_logsSecurityWarningAndFallsBack() {
    ShadowLog.clear();
    String resourceSecret = "resourceDebugSecret";
    storageHelper.saveDebugSecret(DEBUG_SECRET);
    configureMockResourceToken(resourceSecret, /* isDebuggable= */ false);

    Task<String> debugSecretTask =
        DebugAppCheckProvider.determineDebugSecret(mockFirebaseApp, backgroundExecutor);

    assertThat(debugSecretTask.getResult()).isEqualTo(DEBUG_SECRET);
    assertThat(
            hasLogMessage(
                "SECURITY WARNING: App Check debug token found in a non-debuggable Release build! Ignoring token."))
        .isTrue();
    assertThat(hasLogMessage("Debug token loaded from SharedPreferences.")).isTrue();
  }

  @Test
  public void
      testDetermineDebugSecret_resourceTokenInReleaseBuild_noStoredSecret_fallsBackToUuid() {
    ShadowLog.clear();
    String resourceSecret = "resourceDebugSecret";
    configureMockResourceToken(resourceSecret, /* isDebuggable= */ false);

    Task<String> debugSecretTask =
        DebugAppCheckProvider.determineDebugSecret(mockFirebaseApp, backgroundExecutor);

    assertThat(debugSecretTask.getResult()).isNotEqualTo(resourceSecret);
    assertThat(debugSecretTask.getResult()).isEqualTo(storageHelper.retrieveDebugSecret());
    assertThat(
            hasLogMessage(
                "SECURITY WARNING: App Check debug token found in a non-debuggable Release build! Ignoring token."))
        .isTrue();
    assertThat(hasLogMessage("Debug token loaded from auto-generated UUID.")).isTrue();
  }

  @Test
  public void
      exchangeDebugToken_onHttp403FailureWithResourceSource_logsForceRecoveryHintAndFailsTask()
          throws Exception {
    ShadowLog.clear();
    when(mockNetworkClient.getProjectId()).thenReturn(PROJECT_ID);
    when(mockNetworkClient.getAppId()).thenReturn(APP_ID);
    FirebaseException forbiddenException =
        new FirebaseException("Error returned from API. code: 403 body: Permission denied.");
    when(mockNetworkClient.exchangeAttestationForAppCheckToken(
            any(), eq(NetworkClient.DEBUG), eq(mockRetryManager)))
        .thenThrow(forbiddenException);

    DebugAppCheckProvider provider =
        new DebugAppCheckProvider(
            DEBUG_SECRET,
            DebugAppCheckProvider.SecretSource.RESOURCE,
            mockNetworkClient,
            liteExecutor,
            blockingExecutor,
            mockRetryManager);
    Task<AppCheckToken> task = provider.getToken();

    assertThat(task.isSuccessful()).isFalse();
    assertThat(task.getException()).isEqualTo(forbiddenException);
    assertThat(
            hasLogMessage(
                "Debug token was rejected by server. Run 'firebase appcheck:debugtokens:create"
                    + " --force' to provision a new token, then rebuild the app."))
        .isTrue();
    assertThat(
            hasLogMessage(
                "Failed to exchange debug token. If you haven't registered it, you can do so in"
                    + " the Firebase Console: "
                    + String.format(
                        "https://console.firebase.google.com/project/%s/appcheck/apps?selectedAppId=%s",
                        PROJECT_ID, APP_ID)))
        .isTrue();
    assertThat(countLogsContaining(DEBUG_SECRET)).isEqualTo(0);
  }

  @Test
  public void
      exchangeDebugToken_onHttp403FailureWithProviderSource_logsProviderRecoveryHintAndFailsTask()
          throws Exception {
    ShadowLog.clear();
    when(mockNetworkClient.getProjectId()).thenReturn(PROJECT_ID);
    when(mockNetworkClient.getAppId()).thenReturn(APP_ID);
    FirebaseException forbiddenException =
        new FirebaseException("Error returned from API. code: 403 body: Permission denied.");
    when(mockNetworkClient.exchangeAttestationForAppCheckToken(
            any(), eq(NetworkClient.DEBUG), eq(mockRetryManager)))
        .thenThrow(forbiddenException);

    DebugAppCheckProvider provider =
        new DebugAppCheckProvider(
            DEBUG_SECRET,
            DebugAppCheckProvider.SecretSource.PROVIDER,
            mockNetworkClient,
            liteExecutor,
            blockingExecutor,
            mockRetryManager);
    Task<AppCheckToken> task = provider.getToken();

    assertThat(task.isSuccessful()).isFalse();
    assertThat(task.getException()).isEqualTo(forbiddenException);
    assertThat(
            hasLogMessage(
                "Debug token from InternalDebugSecretProvider was rejected by server. Update or"
                    + " register the configured secret."))
        .isTrue();
    assertThat(
            hasLogMessage(
                "Failed to exchange debug token. If you haven't registered it, you can do so in"
                    + " the Firebase Console: "
                    + String.format(
                        "https://console.firebase.google.com/project/%s/appcheck/apps?selectedAppId=%s",
                        PROJECT_ID, APP_ID)))
        .isTrue();
    assertThat(countLogsContaining(DEBUG_SECRET)).isEqualTo(0);
  }

  @Test
  public void
      exchangeDebugToken_onHttp403FailureWithStorageSource_logsRegisterRecoveryHintAndFailsTask()
          throws Exception {
    ShadowLog.clear();
    when(mockNetworkClient.getProjectId()).thenReturn(PROJECT_ID);
    when(mockNetworkClient.getAppId()).thenReturn(APP_ID);
    FirebaseException forbiddenException =
        new FirebaseException("Error returned from API. code: 403 body: Permission denied.");
    when(mockNetworkClient.exchangeAttestationForAppCheckToken(
            any(), eq(NetworkClient.DEBUG), eq(mockRetryManager)))
        .thenThrow(forbiddenException);

    DebugAppCheckProvider provider =
        new DebugAppCheckProvider(
            DEBUG_SECRET,
            DebugAppCheckProvider.SecretSource.STORAGE,
            mockNetworkClient,
            liteExecutor,
            blockingExecutor,
            mockRetryManager);
    Task<AppCheckToken> task = provider.getToken();

    assertThat(task.isSuccessful()).isFalse();
    assertThat(task.getException()).isEqualTo(forbiddenException);
    assertThat(
            hasLogMessage(
                String.format(
                    "Debug token was rejected by server. Register it with: firebase"
                        + " appcheck:debugtokens:create %s --project %s --app %s",
                    DEBUG_SECRET, PROJECT_ID, APP_ID)))
        .isTrue();
    assertThat(
            hasLogMessage(
                "Failed to exchange debug token. If you haven't registered it, you can do so in"
                    + " the Firebase Console: "
                    + String.format(
                        "https://console.firebase.google.com/project/%s/appcheck/apps?selectedAppId=%s",
                        PROJECT_ID, APP_ID)))
        .isTrue();
    assertThat(countLogsContaining(DEBUG_SECRET)).isEqualTo(1);
  }

  @Test
  public void exchangeDebugToken_onNon403FailureWith403InBody_doesNotLogRejectionRecoveryHint()
      throws Exception {
    ShadowLog.clear();
    when(mockNetworkClient.getProjectId()).thenReturn(PROJECT_ID);
    when(mockNetworkClient.getAppId()).thenReturn(APP_ID);
    FirebaseException badRequestException =
        new FirebaseException(
            "Error returned from API. code: 400 body: Invalid request for app 1:4035551234:android:abc.");
    when(mockNetworkClient.exchangeAttestationForAppCheckToken(
            any(), eq(NetworkClient.DEBUG), eq(mockRetryManager)))
        .thenThrow(badRequestException);

    DebugAppCheckProvider provider =
        new DebugAppCheckProvider(
            DEBUG_SECRET,
            DebugAppCheckProvider.SecretSource.RESOURCE,
            mockNetworkClient,
            liteExecutor,
            blockingExecutor,
            mockRetryManager);
    Task<AppCheckToken> task = provider.getToken();

    assertThat(task.isSuccessful()).isFalse();
    assertThat(task.getException()).isEqualTo(badRequestException);
    assertThat(
            hasLogMessage(
                "Debug token was rejected by server. Run 'firebase appcheck:debugtokens:create"
                    + " --force' to provision a new token, then rebuild the app."))
        .isFalse();
    assertThat(countLogsContaining(DEBUG_SECRET)).isEqualTo(0);
  }

  @Test
  public void exchangeDebugToken_onFailureWithResourceSource_omitsDebugSecretFromLog()
      throws Exception {
    ShadowLog.clear();
    when(mockNetworkClient.getProjectId()).thenReturn(PROJECT_ID);
    when(mockNetworkClient.getAppId()).thenReturn(APP_ID);
    when(mockNetworkClient.exchangeAttestationForAppCheckToken(
            any(), eq(NetworkClient.DEBUG), eq(mockRetryManager)))
        .thenThrow(new IOException());

    DebugAppCheckProvider provider =
        new DebugAppCheckProvider(
            DEBUG_SECRET,
            DebugAppCheckProvider.SecretSource.RESOURCE,
            mockNetworkClient,
            liteExecutor,
            blockingExecutor,
            mockRetryManager);
    Task<AppCheckToken> task = provider.getToken();

    assertThat(task.isSuccessful()).isFalse();
    assertThat(
            hasLogMessage(
                "Failed to exchange debug token. If you haven't registered it, you can do so in"
                    + " the Firebase Console: "
                    + String.format(
                        "https://console.firebase.google.com/project/%s/appcheck/apps?selectedAppId=%s",
                        PROJECT_ID, APP_ID)))
        .isTrue();
    assertThat(countLogsContaining(DEBUG_SECRET)).isEqualTo(0);
  }

  @Test
  public void exchangeDebugToken_onFailureWithProviderSource_omitsDebugSecretFromLog()
      throws Exception {
    ShadowLog.clear();
    when(mockNetworkClient.getProjectId()).thenReturn(PROJECT_ID);
    when(mockNetworkClient.getAppId()).thenReturn(APP_ID);
    when(mockNetworkClient.exchangeAttestationForAppCheckToken(
            any(), eq(NetworkClient.DEBUG), eq(mockRetryManager)))
        .thenThrow(new IOException());

    DebugAppCheckProvider provider =
        new DebugAppCheckProvider(
            DEBUG_SECRET,
            DebugAppCheckProvider.SecretSource.PROVIDER,
            mockNetworkClient,
            liteExecutor,
            blockingExecutor,
            mockRetryManager);
    Task<AppCheckToken> task = provider.getToken();

    assertThat(task.isSuccessful()).isFalse();
    assertThat(
            hasLogMessage(
                "Failed to exchange debug token. If you haven't registered it, you can do so in"
                    + " the Firebase Console: "
                    + String.format(
                        "https://console.firebase.google.com/project/%s/appcheck/apps?selectedAppId=%s",
                        PROJECT_ID, APP_ID)))
        .isTrue();
    assertThat(countLogsContaining(DEBUG_SECRET)).isEqualTo(0);
  }

  private void configureMockResourceToken(String resourceToken, boolean isDebuggable) {
    Context baseContext = ApplicationProvider.getApplicationContext();
    Context spyContext = spy(baseContext);

    ApplicationInfo appInfo = new ApplicationInfo(baseContext.getApplicationInfo());
    if (isDebuggable) {
      appInfo.flags |= ApplicationInfo.FLAG_DEBUGGABLE;
    } else {
      appInfo.flags &= ~ApplicationInfo.FLAG_DEBUGGABLE;
    }

    doReturn(appInfo).when(spyContext).getApplicationInfo();
    doReturn(resourceToken).when(spyContext).getString(R.string.firebase_app_check_debug_token);
    when(mockFirebaseApp.getApplicationContext()).thenReturn(spyContext);
  }

  private static boolean hasLogMessage(String expectedMessage) {
    return ShadowLog.getLogsForTag(Logger.TAG).stream()
        .anyMatch(log -> expectedMessage.equals(log.msg));
  }

  private static long countLogsContaining(String substring) {
    return ShadowLog.getLogs().stream()
        .filter(log -> log.msg != null && log.msg.contains(substring))
        .count();
  }

  @Test
  public void exchangeDebugToken_onSuccess_setsTaskResult() throws Exception {
    when(mockNetworkClient.exchangeAttestationForAppCheckToken(
            any(), eq(NetworkClient.DEBUG), eq(mockRetryManager)))
        .thenReturn(mockAppCheckTokenResponse);
    when(mockAppCheckTokenResponse.getToken()).thenReturn(APP_CHECK_TOKEN);
    when(mockAppCheckTokenResponse.getTimeToLive()).thenReturn(TIME_TO_LIVE);

    DebugAppCheckProvider provider =
        new DebugAppCheckProvider(
            DEBUG_SECRET, mockNetworkClient, liteExecutor, blockingExecutor, mockRetryManager);
    Task<AppCheckToken> task = provider.getToken();

    verify(mockNetworkClient)
        .exchangeAttestationForAppCheckToken(any(), eq(NetworkClient.DEBUG), eq(mockRetryManager));

    AppCheckToken token = task.getResult();
    assertThat(token).isInstanceOf(DefaultAppCheckToken.class);
    assertThat(token.getToken()).isEqualTo(APP_CHECK_TOKEN);
  }

  @Test
  public void exchangeDebugToken_onFailure_setsTaskException() throws Exception {
    when(mockNetworkClient.exchangeAttestationForAppCheckToken(
            any(), eq(NetworkClient.DEBUG), eq(mockRetryManager)))
        .thenThrow(new IOException());

    DebugAppCheckProvider provider =
        new DebugAppCheckProvider(
            DEBUG_SECRET, mockNetworkClient, liteExecutor, blockingExecutor, mockRetryManager);
    Task<AppCheckToken> task = provider.getToken();

    verify(mockNetworkClient)
        .exchangeAttestationForAppCheckToken(any(), eq(NetworkClient.DEBUG), eq(mockRetryManager));

    assertThat(task.isSuccessful()).isFalse();
    Exception exception = task.getException();
    assertThat(exception).isInstanceOf(IOException.class);
  }

  @Test
  public void exchangeDebugToken_onFailure_logsError() throws Exception {
    ShadowLog.clear();
    when(mockNetworkClient.getProjectId()).thenReturn(PROJECT_ID);
    when(mockNetworkClient.getAppId()).thenReturn(APP_ID);
    when(mockNetworkClient.exchangeAttestationForAppCheckToken(
            any(), eq(NetworkClient.DEBUG), eq(mockRetryManager)))
        .thenThrow(new IOException());

    DebugAppCheckProvider provider =
        new DebugAppCheckProvider(
            DEBUG_SECRET, mockNetworkClient, liteExecutor, blockingExecutor, mockRetryManager);
    Task<AppCheckToken> task = provider.getToken();

    assertThat(task.isSuccessful()).isFalse();

    boolean foundLog =
        hasLogMessage(
            "Failed to exchange debug token ("
                + DEBUG_SECRET
                + "). If you haven't registered it, "
                + "you can do so in the Firebase Console: "
                + String.format(
                    "https://console.firebase.google.com/project/%s/appcheck/apps?selectedAppId=%s",
                    PROJECT_ID, APP_ID));
    assertThat(foundLog).isTrue();
  }

  @Test
  public void getLimitedUseToken_onSuccess_setsTaskResult() throws Exception {
    when(mockNetworkClient.exchangeAttestationForAppCheckToken(
            any(), eq(NetworkClient.DEBUG), eq(mockRetryManager)))
        .thenReturn(mockAppCheckTokenResponse);
    when(mockAppCheckTokenResponse.getToken()).thenReturn(APP_CHECK_TOKEN);
    when(mockAppCheckTokenResponse.getTimeToLive()).thenReturn(TIME_TO_LIVE);

    DebugAppCheckProvider provider =
        new DebugAppCheckProvider(
            DEBUG_SECRET, mockNetworkClient, liteExecutor, blockingExecutor, mockRetryManager);
    Task<AppCheckToken> task = provider.getLimitedUseToken();

    verify(mockNetworkClient)
        .exchangeAttestationForAppCheckToken(
            requestBytesCaptor.capture(), eq(NetworkClient.DEBUG), eq(mockRetryManager));

    byte[] capturedBytes = requestBytesCaptor.getValue();
    JSONObject jsonObject = new JSONObject(new String(capturedBytes, "UTF-8"));
    assertThat(jsonObject.opt(ExchangeDebugTokenRequest.DEBUG_TOKEN_KEY)).isEqualTo(DEBUG_SECRET);
    assertThat(jsonObject.opt(ExchangeDebugTokenRequest.LIMITED_USE_TOKEN_KEY)).isEqualTo(true);

    AppCheckToken token = task.getResult();
    assertThat(token).isInstanceOf(DefaultAppCheckToken.class);
    assertThat(token.getToken()).isEqualTo(APP_CHECK_TOKEN);
  }
}
