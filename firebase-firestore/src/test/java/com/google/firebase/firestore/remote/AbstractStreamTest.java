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

package com.google.firebase.firestore.remote;

import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.firebase.firestore.remote.GrpcCallProviderTest.ControllableNameResolverProvider;
import com.google.firebase.firestore.remote.Stream.StreamCallback;
import com.google.firebase.firestore.util.AsyncQueue;
import com.google.firebase.firestore.util.AsyncQueue.TimerId;
import com.google.firestore.v1.FirestoreGrpc;
import com.google.firestore.v1.ListenRequest;
import com.google.firestore.v1.ListenResponse;
import io.grpc.CallOptions;
import io.grpc.ClientCall;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.NameResolverRegistry;
import io.grpc.okhttp.OkHttpChannelBuilder;
import java.lang.reflect.Field;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mockito;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class AbstractStreamTest {

  private static class TestStream
      extends AbstractStream<ListenRequest, ListenResponse, StreamCallback> {
    TestStream(FirestoreChannel channel, AsyncQueue workerQueue, StreamCallback listener) {
      super(
          channel,
          FirestoreGrpc.getListenMethod(),
          workerQueue,
          TimerId.LISTEN_STREAM_CONNECTION_BACKOFF,
          TimerId.LISTEN_STREAM_IDLE,
          TimerId.HEALTH_CHECK_TIMEOUT,
          listener);
    }

    @Override
    public void onFirst(ListenResponse change) {}

    @Override
    public void onNext(ListenResponse change) {}

    public void write(ListenRequest message) {
      writeRequest(message);
    }
  }

  @Test
  public void writeRequest_whenRealGrpcCallAlreadyCancelled_doesNotThrow() throws Exception {
    AsyncQueue asyncQueue = new AsyncQueue();
    FirestoreChannel firestoreChannel = Mockito.mock(FirestoreChannel.class);
    StreamCallback callback = Mockito.mock(StreamCallback.class);
    TestStream stream = new TestStream(firestoreChannel, asyncQueue, callback);

    ControllableNameResolverProvider resolverProvider = new ControllableNameResolverProvider();
    NameResolverRegistry.getDefaultRegistry().register(resolverProvider);
    ManagedChannel channel =
        OkHttpChannelBuilder.forTarget(resolverProvider.getTarget()).usePlaintext().build();
    try {
      // Resolve the channel so newCall() creates a real ClientCallImpl, then start and cancel it.
      channel.getState(/* requestConnection= */ true);
      assertTrue(resolverProvider.awaitStarted(5, TimeUnit.SECONDS));
      resolverProvider.resolve();

      ClientCall<ListenRequest, ListenResponse> realCall =
          channel.newCall(FirestoreGrpc.getListenMethod(), CallOptions.DEFAULT);
      realCall.start(new ClientCall.Listener<ListenResponse>() {}, new Metadata());
      realCall.cancel("test cancel", null);

      // Confirm real gRPC throws IllegalStateException when sendMessage() is called directly.
      assertThrows(
          IllegalStateException.class,
          () -> realCall.sendMessage(ListenRequest.getDefaultInstance()));

      Field callField = AbstractStream.class.getDeclaredField("call");
      callField.setAccessible(true);
      callField.set(stream, realCall);

      Field stateField = AbstractStream.class.getDeclaredField("state");
      stateField.setAccessible(true);
      stateField.set(stream, AbstractStream.State.Open);

      // writeRequest() catches the real gRPC cancellation IllegalStateException and does not throw.
      asyncQueue.runSync(() -> stream.write(ListenRequest.getDefaultInstance()));
    } finally {
      channel.shutdownNow();
      NameResolverRegistry.getDefaultRegistry().deregister(resolverProvider);
    }
  }

  @Test
  public void writeRequest_whenOtherIllegalStateException_rethrows() throws Exception {
    AsyncQueue asyncQueue = new AsyncQueue();
    FirestoreChannel channel = Mockito.mock(FirestoreChannel.class);
    StreamCallback callback = Mockito.mock(StreamCallback.class);

    TestStream stream = new TestStream(channel, asyncQueue, callback);

    @SuppressWarnings("unchecked")
    ClientCall<ListenRequest, ListenResponse> mockCall = Mockito.mock(ClientCall.class);

    // Simulate unexpected IllegalStateException (for example, invalid internal state)
    Mockito.doThrow(new IllegalStateException("unrelated stream state error"))
        .when(mockCall)
        .sendMessage(Mockito.any());

    Field callField = AbstractStream.class.getDeclaredField("call");
    callField.setAccessible(true);
    callField.set(stream, mockCall);

    Field stateField = AbstractStream.class.getDeclaredField("state");
    stateField.setAccessible(true);
    stateField.set(stream, AbstractStream.State.Open);

    // Non-cancellation IllegalStateException must be re-thrown by writeRequest().
    assertThrows(
        RuntimeException.class,
        () -> asyncQueue.runSync(() -> stream.write(ListenRequest.getDefaultInstance())));
  }
}
