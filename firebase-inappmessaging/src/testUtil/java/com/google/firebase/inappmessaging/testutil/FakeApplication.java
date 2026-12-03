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

package com.google.firebase.inappmessaging.testutil;

import android.app.Application;
import android.content.Context;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An {@link Application} that delegates to a real {@link Context} and lets tests override how
 * individual files are opened, for example to exercise storage failures.
 *
 * <p>Use this instead of mocking or spying {@link Application}.
 */
public class FakeApplication extends Application {

  /** Opens a file for reading on behalf of {@link #openFileInput(String)}. */
  public interface FileInputOpener {
    FileInputStream open() throws FileNotFoundException;
  }

  /** Opens a file for writing on behalf of {@link #openFileOutput(String, int)}. */
  public interface FileOutputOpener {
    FileOutputStream open() throws FileNotFoundException;
  }

  private final Map<String, FileInputOpener> fileInputOpeners = new ConcurrentHashMap<>();
  private final Map<String, FileOutputOpener> fileOutputOpeners = new ConcurrentHashMap<>();

  public FakeApplication(Context base) {
    attachBaseContext(base);
  }

  /** Makes {@link #openFileInput(String)} use {@code opener} for {@code fileName}. */
  public void setFileInputOpener(String fileName, FileInputOpener opener) {
    fileInputOpeners.put(fileName, opener);
  }

  /** Makes {@link #openFileOutput(String, int)} use {@code opener} for {@code fileName}. */
  public void setFileOutputOpener(String fileName, FileOutputOpener opener) {
    fileOutputOpeners.put(fileName, opener);
  }

  @Override
  public Context getApplicationContext() {
    return this;
  }

  @Override
  public FileInputStream openFileInput(String name) throws FileNotFoundException {
    FileInputOpener opener = fileInputOpeners.get(name);
    return opener != null ? opener.open() : super.openFileInput(name);
  }

  @Override
  public FileOutputStream openFileOutput(String name, int mode) throws FileNotFoundException {
    FileOutputOpener opener = fileOutputOpeners.get(name);
    return opener != null ? opener.open() : super.openFileOutput(name, mode);
  }
}
