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

package com.google.firebase.inappmessaging.internal;

import static com.google.common.truth.Truth.assertThat;

import android.app.Application;
import androidx.test.core.app.ApplicationProvider;
import com.google.internal.firebase.inappmessaging.v1.sdkserving.FetchEligibleCampaignsResponse;
import com.google.protobuf.Parser;
import io.reactivex.observers.TestObserver;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public class ProtoStorageClientTest {
  private static final String FILE_NAME = "file";
  private static final byte[] CORRUPT_CONTENTS = "corrupt-non-proto-contents".getBytes();
  private final FetchEligibleCampaignsResponse response =
      FetchEligibleCampaignsResponse.newBuilder().setExpirationEpochTimestampMillis(1234L).build();
  private final Parser<FetchEligibleCampaignsResponse> parser =
      FetchEligibleCampaignsResponse.parser();
  private Application application;
  private ProtoStorageClient protoStorageClient;
  private File file;

  @Before
  public void setup() {
    application = ApplicationProvider.getApplicationContext();
    file = new File(application.getFilesDir(), FILE_NAME);
    protoStorageClient = new ProtoStorageClient(application, FILE_NAME);
  }

  @Test
  public void write_noFailure_writesBytes() throws IOException {
    protoStorageClient.write(response).test().assertComplete();

    assertThat(Files.readAllBytes(file.toPath())).isEqualTo(response.toByteArray());
  }

  @Test
  public void write_noFailure_completes() {
    TestObserver<Void> subscriber = protoStorageClient.write(response).test();

    subscriber.assertComplete();
  }

  @Test
  public void write_onFailure_notfiedError() {
    assertThat(file.mkdir()).isTrue();

    TestObserver<Void> subscriber = protoStorageClient.write(response).test();

    subscriber.assertError(FileNotFoundException.class);
  }

  @Test
  public void read_noFailure_readsBytes() throws IOException {
    Files.write(file.toPath(), response.toByteArray());

    TestObserver<FetchEligibleCampaignsResponse> subscriber =
        protoStorageClient.read(parser).test();

    assertThat(subscriber.getEvents().get(0)).containsExactly(response);
  }

  @Test
  public void read_onFailure_propagatesException() {
    ProtoStorageClient invalidPathClient = new ProtoStorageClient(application, "dir/file");

    TestObserver<FetchEligibleCampaignsResponse> subscriber = invalidPathClient.read(parser).test();

    subscriber.assertError(IllegalArgumentException.class);
  }

  @Test
  public void read_onFileNotFound_absorbsError() {
    TestObserver<FetchEligibleCampaignsResponse> subscriber =
        protoStorageClient.read(parser).test();

    subscriber.assertNoErrors();
    subscriber.assertNoValues();
  }

  @Test
  public void read_onParsingException_absorbsError() throws IOException {
    Files.write(file.toPath(), CORRUPT_CONTENTS);

    TestObserver<FetchEligibleCampaignsResponse> subscriber =
        protoStorageClient.read(parser).test();

    subscriber.assertNoErrors();
    subscriber.assertNoValues();
  }
}
