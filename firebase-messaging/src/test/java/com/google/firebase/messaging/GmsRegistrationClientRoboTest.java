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
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.util.Log;
import android.util.Pair;
import androidx.test.core.app.ApplicationProvider;
import com.google.android.gms.cloudmessaging.CloudMessagingClient;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.api.Status;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.installations.FirebaseInstallationsApi;
import com.google.firebase.installations.FirebaseInstallationsException;
import com.google.firebase.installations.InstallationTokenResult;
import com.google.firebase.messaging.shadows.ShadowPreconditions;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.annotation.LooperMode.Mode;
import org.robolectric.shadows.ShadowLooper;

@RunWith(RobolectricTestRunner.class)
@Config(shadows = ShadowPreconditions.class)
@LooperMode(Mode.PAUSED)
public class GmsRegistrationClientRoboTest {
  private static final String LOG_TAG = "GmsRegistrationClientRoboTest";
  private static final String TEST_TOKEN = "test_token";
  private static final String TEST_FID = "test_fid";
  private static final String SENDER_ID = "1234567890";
  private static final String API_KEY = "test_api_key";
  private static final String APP_ID = "1:1234567890:android:321abc456def7890";

  @Mock private FirebaseInstallationsApi mockFirebaseInstallationsApi;
  @Mock private GmsRpc mockGmsRpc;
  @Mock private Metadata metadata;

  private CloudMessagingClient proxyCloudMessagingClient;
  private GmsRegistrationClient client;
  private Context context;
  private FirebaseApp firebaseApp;

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Before
  public void setUp() throws Exception {
    context = ApplicationProvider.getApplicationContext();

    FirebaseOptions options =
        new FirebaseOptions.Builder()
            .setApplicationId(APP_ID)
            .setProjectId("test_project_id")
            .setApiKey(API_KEY)
            .setGcmSenderId(SENDER_ID)
            .build();
    FirebaseApp.clearInstancesForTest();
    firebaseApp = FirebaseApp.initializeApp(context, options);

    InstallationTokenResult tokenResult =
        InstallationTokenResult.builder()
            .setToken(TEST_TOKEN)
            .setTokenExpirationTimestamp(0)
            .setTokenCreationTimestamp(0)
            .build();
    when(mockFirebaseInstallationsApi.getToken(false)).thenReturn(Tasks.forResult(tokenResult));
    when(mockFirebaseInstallationsApi.getId()).thenReturn(Tasks.forResult(TEST_FID));

    proxyCloudMessagingClient =
        (CloudMessagingClient)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {CloudMessagingClient.class},
                (proxy, method, args) -> {
                  Log.d(LOG_TAG, "Proxy called: " + method.getName());
                  if (method.getName().equals("register")
                      || method.getName().equals("registerApp")) {
                    return Tasks.forResult(TEST_FID);
                  } else if (method.getName().equals("unregister")
                      || method.getName().equals("unregisterApp")) {
                    return Tasks.forResult(null);
                  }
                  // For Object methods like toString, hashCode
                  if (method.getName().equals("toString")) return "Proxy(CloudMessagingClient)";

                  return Tasks.forResult(
                      null); // default to a completed task instead of null to avoid NPE
                });

    client =
        new GmsRegistrationClient(
            firebaseApp,
            mockFirebaseInstallationsApi,
            mockGmsRpc,
            proxyCloudMessagingClient,
            metadata);
  }

  private void setV1RegistrationEnabled(boolean enabled) throws Exception {
    ApplicationInfo applicationInfo =
        shadowOf(context.getPackageManager())
            .getInternalMutablePackageInfo(context.getPackageName())
            .applicationInfo;
    if (applicationInfo.metaData == null) {
      applicationInfo.metaData = new Bundle();
    }
    applicationInfo.metaData.putBoolean("firebase_messaging_installation_id_enabled", enabled);

    // Some Robolectric versions require setting it directly on the context's ApplicationInfo too:
    if (context.getApplicationInfo().metaData == null) {
      context.getApplicationInfo().metaData = new Bundle();
    }
    context
        .getApplicationInfo()
        .metaData
        .putBoolean("firebase_messaging_installation_id_enabled", enabled);
  }

  private <T> T awaitTaskOnBackground(Task<T> task) throws Exception {
    ShadowLooper.idleMainLooper();
    return Tasks.await(task, 5, java.util.concurrent.TimeUnit.SECONDS);
  }

  @Test
  public void testIsV1RegistrationEnabled_defaultsToFalse() {
    assertThat(client.isV1RegistrationEnabled()).isFalse();
  }

  @Test
  public void testIsV1RegistrationEnabled_whenEnabledInManifest() throws Exception {
    setV1RegistrationEnabled(true);
    assertThat(client.isV1RegistrationEnabled()).isTrue();
  }

  @Test
  public void testRegister_legacyFlow() throws Exception {
    setV1RegistrationEnabled(false);
    when(mockGmsRpc.getToken(false)).thenReturn(Tasks.forResult("legacy_token"));

    Task<String> task = client.register();

    assertThat(awaitTaskOnBackground(task)).isEqualTo("legacy_token");
    verify(mockGmsRpc).getToken(false);
  }

  @Test
  public void testRegister_v1Flow_success() throws Exception {
    setV1RegistrationEnabled(true);
    when(mockGmsRpc.getToken(true)).thenReturn(Tasks.forResult(TEST_FID));
    // haveV1RegistrationSupport currently returns false, so fallback is used

    Task<String> task = client.register();

    // The stubbed `register` request above returns "test_token_fid_test_fid".
    // The actual install ID is "test_fid" and it is checked by `validateToken`.
    // Validating it works out:
    assertThat(awaitTaskOnBackground(task)).isEqualTo(TEST_FID);
  }

  @Test
  public void testUnregister_legacyFlow() throws Exception {
    setV1RegistrationEnabled(false);
    when(mockGmsRpc.deleteToken(false)).thenReturn(Tasks.forResult(null));

    Task<?> task = client.unregister();

    assertThat(awaitTaskOnBackground(task)).isNull();
    verify(mockGmsRpc).deleteToken(false);
  }

  @Test
  public void testUnregister_v1Flow() throws Exception {
    setV1RegistrationEnabled(true);
    when(mockGmsRpc.deleteToken(true)).thenReturn(Tasks.forResult(null));

    Task<?> task = client.unregister();

    assertThat(awaitTaskOnBackground(task)).isNull();
  }

  @Test
  public void testRegister_v1Flow_withSupport_success() throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1

    Task<String> task = client.register();

    assertThat(awaitTaskOnBackground(task)).isEqualTo(TEST_FID);
  }

  @Test
  public void testRegister_v1Flow_getTokenFailure() throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1

    // Mock getToken to fail
    Exception exception = new Exception("Simulated FIS Failure");
    when(mockFirebaseInstallationsApi.getToken(false)).thenReturn(Tasks.forException(exception));

    Task<String> task = client.register();

    ExecutionException e =
        assertThrows(ExecutionException.class, () -> awaitTaskOnBackground(task));
    assertThat(e.getCause()).hasMessageThat().contains("Simulated FIS Failure");
  }

  @Test
  public void testRegister_v1Flow_getIdFailure() throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1

    // Mock getId to fail
    Exception exception = new Exception("Simulated FIS ID Failure");
    when(mockFirebaseInstallationsApi.getId()).thenReturn(Tasks.forException(exception));

    Task<String> task = client.register();

    ExecutionException e =
        assertThrows(ExecutionException.class, () -> awaitTaskOnBackground(task));
    assertThat(e.getCause()).hasMessageThat().contains("Simulated FIS ID Failure");
  }

  @Test
  public void testRegister_v1Flow_withSupport_fidAlreadyUsed_retriesAndSucceeds() throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1

    AtomicInteger callCount = new AtomicInteger(0);
    CloudMessagingClient fakeCloudMessagingClient =
        (CloudMessagingClient)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {CloudMessagingClient.class},
                (proxy, method, args) -> {
                  if (method.getName().equals("register")
                      || method.getName().equals("registerApp")) {
                    if (callCount.getAndIncrement() == 0) {
                      return Tasks.forException(new Exception("FID_ALREADY_USED: test error"));
                    }
                    return Tasks.forResult(TEST_FID);
                  }
                  return Tasks.forResult(null);
                });

    client =
        new GmsRegistrationClient(
            firebaseApp,
            mockFirebaseInstallationsApi,
            mockGmsRpc,
            fakeCloudMessagingClient,
            metadata);

    Task<String> task = client.register();

    assertThat(awaitTaskOnBackground(task)).isEqualTo(TEST_FID);
    assertThat(callCount.get()).isEqualTo(2);
  }

  @Test
  public void testRegister_v1Flow_withSupport_fidAlreadyUsed_retriesAndFails() throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1

    AtomicInteger callCount = new AtomicInteger(0);
    CloudMessagingClient fakeCloudMessagingClient =
        (CloudMessagingClient)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {CloudMessagingClient.class},
                (proxy, method, args) -> {
                  if (method.getName().equals("register")
                      || method.getName().equals("registerApp")) {
                    int count = callCount.getAndIncrement();
                    if (count == 0) {
                      return Tasks.forException(new Exception("FID_ALREADY_USED: test error 1"));
                    }
                    return Tasks.forException(new Exception("FID_ALREADY_USED: test error 2"));
                  }
                  return Tasks.forResult(null);
                });

    client =
        new GmsRegistrationClient(
            firebaseApp,
            mockFirebaseInstallationsApi,
            mockGmsRpc,
            fakeCloudMessagingClient,
            metadata);

    Task<String> task = client.register();

    ExecutionException e =
        assertThrows(ExecutionException.class, () -> awaitTaskOnBackground(task));
    assertThat(e.getCause()).hasMessageThat().contains("FID_ALREADY_USED: test error 2");
    assertThat(callCount.get()).isEqualTo(2);
  }

  @Test
  public void testRegister_v1Flow_withSupport_otherException_doesNotRetry() throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1

    AtomicInteger callCount = new AtomicInteger(0);
    CloudMessagingClient fakeCloudMessagingClient =
        (CloudMessagingClient)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {CloudMessagingClient.class},
                (proxy, method, args) -> {
                  if (method.getName().equals("register")
                      || method.getName().equals("registerApp")) {
                    callCount.incrementAndGet();
                    return Tasks.forException(new Exception("Simulated Other Failure"));
                  }
                  return Tasks.forResult(null);
                });

    client =
        new GmsRegistrationClient(
            firebaseApp,
            mockFirebaseInstallationsApi,
            mockGmsRpc,
            fakeCloudMessagingClient,
            metadata);

    Task<String> task = client.register();

    ExecutionException e =
        assertThrows(ExecutionException.class, () -> awaitTaskOnBackground(task));
    assertThat(e.getCause()).hasMessageThat().contains("Simulated Other Failure");
    assertThat(callCount.get()).isEqualTo(1);
  }

  @Test
  public void testRegister_legacyFlow_transientFailure_isRetryable() throws Exception {
    for (String error :
        new String[] {"SERVICE_NOT_AVAILABLE", "INTERNAL_SERVER_ERROR", "InternalServerError"}) {
      when(mockGmsRpc.getToken(false)).thenReturn(Tasks.forException(new IOException(error)));

      assertThat(GmsRegistrationClient.isRetryableRegistrationFailure(getRegisterFailure()))
          .isTrue();
    }
  }

  @Test
  public void testRegister_legacyFlow_permanentFailure_isNotRetryable() throws Exception {
    when(mockGmsRpc.getToken(false))
        .thenReturn(Tasks.forException(new IOException("AUTHENTICATION_FAILED")));

    assertThat(GmsRegistrationClient.isRetryableRegistrationFailure(getRegisterFailure()))
        .isFalse();
  }

  @Test
  public void testRegister_v1Flow_transientFailure_isRetryable() throws Exception {
    for (int statusCode :
        new int[] {
          CommonStatusCodes.NETWORK_ERROR,
          CommonStatusCodes.INTERNAL_ERROR,
          CommonStatusCodes.TIMEOUT,
          CommonStatusCodes.CONNECTION_SUSPENDED_DURING_CALL,
          CommonStatusCodes.RECONNECTION_TIMED_OUT_DURING_UPDATE,
          CommonStatusCodes.RECONNECTION_TIMED_OUT
        }) {
      setV1RegistrationFailure(new ApiException(new Status(statusCode)));

      assertThat(GmsRegistrationClient.isRetryableRegistrationFailure(getRegisterFailure()))
          .isTrue();
    }
  }

  @Test
  public void testRegister_v1Flow_permanentFailure_isNotRetryable() throws Exception {
    setV1RegistrationFailure(new ApiException(new Status(CommonStatusCodes.DEVELOPER_ERROR)));

    assertThat(GmsRegistrationClient.isRetryableRegistrationFailure(getRegisterFailure()))
        .isFalse();
  }

  @Test
  public void testRegister_v1Flow_transientFisFailure_isRetryable() throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1
    for (FirebaseInstallationsException.Status status :
        new FirebaseInstallationsException.Status[] {
          FirebaseInstallationsException.Status.UNAVAILABLE,
          FirebaseInstallationsException.Status.TOO_MANY_REQUESTS
        }) {
      when(mockFirebaseInstallationsApi.getToken(false))
          .thenReturn(Tasks.forException(new FirebaseInstallationsException(status)));

      assertThat(GmsRegistrationClient.isRetryableRegistrationFailure(getRegisterFailure()))
          .isTrue();
    }
  }

  @Test
  public void testRegister_v1Flow_permanentFisFailure_isNotRetryable() throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1
    when(mockFirebaseInstallationsApi.getToken(false))
        .thenReturn(
            Tasks.forException(
                new FirebaseInstallationsException(
                    FirebaseInstallationsException.Status.BAD_CONFIG)));

    assertThat(GmsRegistrationClient.isRetryableRegistrationFailure(getRegisterFailure()))
        .isFalse();
  }

  /** Makes the V1 registration requests of {@link #client} fail with the given exception. */
  private void setV1RegistrationFailure(Exception failure) throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1
    CloudMessagingClient failingCloudMessagingClient =
        (CloudMessagingClient)
            Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {CloudMessagingClient.class},
                (proxy, method, args) -> Tasks.forException(failure));
    client =
        new GmsRegistrationClient(
            firebaseApp,
            mockFirebaseInstallationsApi,
            mockGmsRpc,
            failingCloudMessagingClient,
            metadata);
  }

  private ExecutionException getRegisterFailure() {
    return assertThrows(ExecutionException.class, () -> awaitTaskOnBackground(client.register()));
  }

  @Test
  public void testUnregister_v1Flow_withSupport_success() throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1

    Task<?> task = client.unregister();

    assertThat(awaitTaskOnBackground(task)).isNull();
  }

  @Test
  public void testUnregister_v1Flow_getTokenFailure() throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1

    // Mock getToken to fail
    Exception exception = new Exception("Simulated FIS Failure");
    when(mockFirebaseInstallationsApi.getToken(false)).thenReturn(Tasks.forException(exception));

    Task<?> task = client.unregister();

    ExecutionException e =
        assertThrows(ExecutionException.class, () -> awaitTaskOnBackground(task));
    assertThat(e.getCause()).hasMessageThat().contains("Simulated FIS Failure");
  }

  @Test
  public void testUnregister_v1Flow_getIdFailure() throws Exception {
    setV1RegistrationEnabled(true);
    when(metadata.getGmsVersionCode()).thenReturn(261200000); // support V1

    // Mock getId to fail
    Exception exception = new Exception("Simulated FIS ID Failure");
    when(mockFirebaseInstallationsApi.getId()).thenReturn(Tasks.forException(exception));

    Task<?> task = client.unregister();

    ExecutionException e =
        assertThrows(ExecutionException.class, () -> awaitTaskOnBackground(task));
    assertThat(e.getCause()).hasMessageThat().contains("Simulated FIS ID Failure");
  }

  @Test
  public void testFetchFidCredentials_success() throws Exception {
    Method method =
        GmsRegistrationClient.class.getDeclaredMethod("fetchFidCredentials", ExecutorService.class);
    method.setAccessible(true);
    @SuppressWarnings("unchecked")
    Task<Pair<String, String>> task =
        (Task<Pair<String, String>>) method.invoke(client, FcmExecutors.newNetworkIOExecutor());

    Pair<String, String> result = awaitTaskOnBackground(task);
    assertThat(result.first).isEqualTo(TEST_FID);
    assertThat(result.second).isEqualTo(TEST_TOKEN);
    InOrder inOrder = inOrder(mockFirebaseInstallationsApi);
    inOrder.verify(mockFirebaseInstallationsApi).getToken(false);
    inOrder.verify(mockFirebaseInstallationsApi).getId();
  }

  @Test
  public void testFetchFidCredentials_getTokenFailure() throws Exception {
    Exception exception = new Exception("Simulated FIS Token Failure");
    when(mockFirebaseInstallationsApi.getToken(false)).thenReturn(Tasks.forException(exception));

    Method method =
        GmsRegistrationClient.class.getDeclaredMethod("fetchFidCredentials", ExecutorService.class);
    method.setAccessible(true);
    @SuppressWarnings("unchecked")
    Task<Pair<String, String>> task =
        (Task<Pair<String, String>>) method.invoke(client, FcmExecutors.newNetworkIOExecutor());

    ExecutionException e =
        assertThrows(ExecutionException.class, () -> awaitTaskOnBackground(task));
    assertThat(e.getCause()).hasMessageThat().contains("Simulated FIS Token Failure");
    verify(mockFirebaseInstallationsApi).getToken(false);
    verify(mockFirebaseInstallationsApi, never()).getId();
  }

  @Test
  public void testFetchFidCredentials_getIdFailure() throws Exception {
    Exception exception = new Exception("Simulated FIS ID Failure");
    when(mockFirebaseInstallationsApi.getId()).thenReturn(Tasks.forException(exception));

    Method method =
        GmsRegistrationClient.class.getDeclaredMethod("fetchFidCredentials", ExecutorService.class);
    method.setAccessible(true);
    @SuppressWarnings("unchecked")
    Task<Pair<String, String>> task =
        (Task<Pair<String, String>>) method.invoke(client, FcmExecutors.newNetworkIOExecutor());

    ExecutionException e =
        assertThrows(ExecutionException.class, () -> awaitTaskOnBackground(task));
    assertThat(e.getCause()).hasMessageThat().contains("Simulated FIS ID Failure");
    verify(mockFirebaseInstallationsApi).getToken(false);
    verify(mockFirebaseInstallationsApi).getId();
  }
}
