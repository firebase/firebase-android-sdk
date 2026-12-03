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

import androidx.test.core.app.ApplicationProvider;
import com.google.firebase.inappmessaging.testutil.FakeApplication;
import com.google.internal.firebase.inappmessaging.v1.sdkserving.FetchEligibleCampaignsResponse;
import com.google.protobuf.Parser;
import io.reactivex.observers.TestObserver;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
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
  private ProtoStorageClient protoStorageClient;
  private FakeApplication application;
  private File file;
  private TrackingFileOutputStream fileOutputStream;
  private TrackingFileInputStream fileInputStream;

  /** A real {@link FileOutputStream} that records whether it was closed and can fail on write. */
  private static class TrackingFileOutputStream extends FileOutputStream {
    boolean failOnWrite;
    boolean closed;

    TrackingFileOutputStream(File file) throws FileNotFoundException {
      super(file);
    }

    @Override
    public void write(byte[] bytes) throws IOException {
      if (failOnWrite) {
        throw new IOException();
      }
      super.write(bytes);
    }

    @Override
    public void close() throws IOException {
      closed = true;
      super.close();
    }
  }

  /** A real {@link FileInputStream} that records whether it was closed. */
  private static class TrackingFileInputStream extends FileInputStream {
    boolean closed;

    TrackingFileInputStream(File file) throws FileNotFoundException {
      super(file);
    }

    @Override
    public void close() throws IOException {
      closed = true;
      super.close();
    }
  }

  @Before
  public void setup() throws IOException {
    application = new FakeApplication(ApplicationProvider.getApplicationContext());
    file = new File(application.getFilesDir(), FILE_NAME);
    Files.write(file.toPath(), response.toByteArray());
    fileInputStream = new TrackingFileInputStream(file);
    application.setFileInputOpener(FILE_NAME, () -> fileInputStream);
    application.setFileOutputOpener(
        FILE_NAME,
        () -> {
          fileOutputStream = new TrackingFileOutputStream(file);
          return fileOutputStream;
        });
    protoStorageClient = new ProtoStorageClient(application, FILE_NAME);
  }

  @Test
  public void write_noFailure_writesBytes() throws IOException {
    Files.write(file.toPath(), new byte[0]);

    protoStorageClient.write(response).subscribe();

    assertThat(Files.readAllBytes(file.toPath())).isEqualTo(response.toByteArray());
  }

  @Test
  public void write_noFailure_completes() {
    TestObserver<Void> subscriber = protoStorageClient.write(response).test();

    subscriber.assertComplete();
  }

  @Test
  public void write_onFailure_notfiedError() throws IOException {
    application.setFileOutputOpener(
        FILE_NAME,
        () -> {
          throw new FileNotFoundException();
        });

    TestObserver<Void> subscriber = protoStorageClient.write(response).test();

    subscriber.assertError(FileNotFoundException.class);
  }

  @Test
  public void write_noFailure_closesStream() throws IOException {
    protoStorageClient.write(response).subscribe();

    assertThat(fileOutputStream.closed).isTrue();
  }

  @Test
  public void write_withFailureOpeningFile_doesNotOpenStream() throws IOException {
    application.setFileOutputOpener(
        FILE_NAME,
        () -> {
          throw new FileNotFoundException();
        });

    protoStorageClient.write(response).subscribe(() -> {}, e -> {});

    assertThat(fileOutputStream).isNull();
  }

  @Test
  public void write_withFailureWriting_closesStream() throws IOException {
    application.setFileOutputOpener(
        FILE_NAME,
        () -> {
          fileOutputStream = new TrackingFileOutputStream(file);
          fileOutputStream.failOnWrite = true;
          return fileOutputStream;
        });

    TestObserver<Void> subscriber = protoStorageClient.write(response).test();

    subscriber.assertError(IOException.class);
    assertThat(fileOutputStream.closed).isTrue();
  }

  @Test
  public void read_noFailure_readsBytes() {
    TestObserver<FetchEligibleCampaignsResponse> subscriber =
        protoStorageClient.read(parser).test();

    assertThat(subscriber.getEvents().get(0)).containsExactly(response);
  }

  @Test
  public void read_onFailure_propagatesException() throws IOException {
    application.setFileInputOpener(
        FILE_NAME,
        () -> {
          throw new NullPointerException();
        });

    TestObserver<FetchEligibleCampaignsResponse> subscriber =
        protoStorageClient.read(parser).test();

    subscriber.assertError(NullPointerException.class);
  }

  @Test
  public void read_onFileNotFound_absorbsError() throws IOException {
    application.setFileInputOpener(
        FILE_NAME,
        () -> {
          throw new FileNotFoundException();
        });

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

  @Test
  public void read_noFailure_closesStream() throws IOException {
    protoStorageClient.read(parser).subscribe();

    assertThat(fileInputStream.closed).isTrue();
  }

  @Test
  public void read_withFailureOpeningFile_doesNotCloseStream() throws IOException {
    application.setFileInputOpener(
        FILE_NAME,
        () -> {
          throw new FileNotFoundException();
        });

    protoStorageClient.read(parser).subscribe();

    assertThat(fileInputStream.closed).isFalse();
  }

  @Test
  public void read_withFailureReading_closesStream() throws IOException {
    Files.write(file.toPath(), CORRUPT_CONTENTS);

    protoStorageClient.read(parser).subscribe();

    assertThat(fileInputStream.closed).isTrue();
  }
}
