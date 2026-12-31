/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.firebase.sql.core

// The codes of the errors that the SDK finds itself: each is the code of a FirebaseSqlException
// with the category CLIENT and no status. The other Firebase SQL SDKs use the same codes.

/**
 * The code of the [com.google.firebase.sql.FirebaseSqlException] for a header that the SDK
 * reserves.
 */
internal const val RESERVED_HEADER_CODE = "RESERVED_HEADER"

/**
 * The code of the [com.google.firebase.sql.FirebaseSqlException] for a call of
 * `FirebaseSql.getInstance()` whose settings are not equal to the settings of the existing
 * `FirebaseSql` instance for its app and config.
 */
internal const val ALREADY_INITIALIZED_CODE = "ALREADY_INITIALIZED"

/**
 * The code of the [com.google.firebase.sql.FirebaseSqlException] for a call on a terminated
 * `FirebaseSql` instance.
 */
internal const val TERMINATED_CODE = "TERMINATED"
