/*
 * Copyright 2024 Google LLC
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

package com.google.firebase.dataconnect.testutil

import com.google.firebase.FirebaseApp
import com.google.firebase.dataconnect.DataConnectSettings
import com.google.firebase.dataconnect.OperationRef
import com.google.firebase.util.nextAlphanumericString
import io.kotest.assertions.print.print
import io.kotest.matchers.Matcher
import io.kotest.matchers.MatcherResult
import io.kotest.matchers.neverNullMatcher
import io.kotest.matchers.should
import io.kotest.matchers.shouldNot
import java.util.UUID
import java.util.regex.Pattern
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.withContext
import org.junit.Assert

/**
 * Creates and returns a [Matcher] that can be used with kotest assertions for verifying that a
 * string contains the given string with non-abutting text. See [shouldContainWithNonAbuttingText]
 * for full details.
 */
fun containWithNonAbuttingText(s: String, ignoreCase: Boolean = false): Matcher<String?> =
  neverNullMatcher { value ->
    val fullPattern = "(^|\\W)${Pattern.quote(s)}($|\\W)"
    val expr =
      if (ignoreCase) {
        Pattern.compile(fullPattern, Pattern.CASE_INSENSITIVE)
      } else {
        Pattern.compile(fullPattern)
      }

    MatcherResult(
      expr.matcher(value).find(),
      {
        "${value.print().value} should contain the substring ${s.print().value} with non-abutting text"
      },
      {
        "${value.print().value} should not contain the substring ${s.print().value} with non-abutting text"
      },
    )
  }

/**
 * Asserts that a string contains another string, verifying that the character immediately preceding
 * the text, if any, is a non-word character, and that the character immediately following the text,
 * if any, is also a non-word character. This effectively verifies that the given string is included
 * in a string without being "mashed" into adjacent text, such as can happen when constructing error
 * messages and forgetting to leave a space between words.
 */
infix fun String?.shouldContainWithNonAbuttingText(s: String): String? {
  this should containWithNonAbuttingText(s, ignoreCase = false)
  return this
}

/** Same as [shouldContainWithNonAbuttingText] but ignoring case. */
infix fun String?.shouldContainWithNonAbuttingTextIgnoringCase(s: String): String? {
  this should containWithNonAbuttingText(s, ignoreCase = true)
  return this
}

/**
 * Creates and returns a [Matcher] that can be used with kotest assertions for verifying that a
 * string contains a lone surrogate (lone surrogates do not represent any Unicode character). See
 * http://goo.gle/4hiU2qs for details.
 */
fun containLoneSurrogate(): Matcher<String?> = neverNullMatcher { value ->
  val loneSurrogateIndices = mutableListOf<Int>()
  var i = 0
  while (i < value.length) {
    val char = value[i]
    val isLoneSurrogate =
      if (char.isHighSurrogate()) {
        if (i + 1 == value.length) {
          true
        } else if (value[i + 1].isLowSurrogate()) {
          i++
          false
        } else {
          true
        }
      } else if (char.isLowSurrogate()) {
        true
      } else {
        false
      }

    if (isLoneSurrogate) {
      loneSurrogateIndices.add(i)
    }
    i++
  }

  MatcherResult(
    loneSurrogateIndices.isNotEmpty(),
    { "${value.print().value} should contain at least one lone surrogate" },
    {
      "${value.print().value} should not contain any lone surrogates, but found " +
        loneSurrogateIndices.size +
        ": " +
        loneSurrogateIndices.joinToString { index ->
          "0x${value[index].code.toString(16)} at index $index"
        }
    },
  )
}

/**
 * Asserts that a string does not contain any lone surrogates (lone surrogates do not represent any
 * Unicode character). See http://goo.gle/4hiU2qs for details.
 */
fun String?.shouldNotContainLoneSurrogates(): String? {
  this shouldNot containLoneSurrogate()
  return this
}

/**
 * Calls [kotlinx.coroutines.delay] in such a way that it _really_ will delay, even when called from
 * [kotlinx.coroutines.test.runTest], which _skips_ delays. This is achieved by switching contexts
 * to a dispatcher that does _not_ use the [kotlinx.coroutines.test.TestCoroutineScheduler]
 * scheduler and, therefore, will actually delay, as measured by a wall clock.
 */
suspend fun delayIgnoringTestScheduler(duration: Duration) {
  withContext(Dispatchers.Default) { delay(duration) }
}

/** Delays the current coroutine until the given predicate returns `true`. */
suspend fun delayUntil(name: String? = null, predicate: () -> Boolean) {
  while (!predicate()) {
    try {
      delayIgnoringTestScheduler(0.2.seconds)
    } catch (e: CancellationException) {
      throw DelayUntilTimeoutException("delayUntil(name=$name) cancelled")
    }
  }
}

/**
 * Generates and returns a random UUID in its string format.
 *
 * The returned string will be a UUID with all dashes removed, because Data Connect will remove the
 * dashes before writing the value to the database (see cl/629562890).
 */
fun randomId(): String = UUID.randomUUID().toString().replace("-", "")

class DelayUntilTimeoutException(message: String) : Exception(message)

/**
 * Calls `Assert.fail()`, but also returns `Nothing` so that the Kotlin compiler can do better type
 * deduction for code that follows this `fail()` call.
 */
@Deprecated(
  "Use io.kotest.assertions.fail instead",
  replaceWith = ReplaceWith("fail(message)", "io.kotest.assertions.fail"),
)
fun fail(message: String): Nothing {
  Assert.fail(message)
  throw IllegalStateException("Should never get here")
}

/**
 * The largest positive integer value that can be represented by a 64-bit double.
 *
 * Taken from `Number.MAX_SAFE_INTEGER` in JavaScript.
 */
const val MAX_SAFE_INTEGER = 9007199254740991.0

/**
 * Generates and returns a random, valid string suitable to be the "name" of a [FirebaseApp].
 *
 * @param key A hardcoded random string that will be incorporated into the returned string; useful
 *   for correlating the application ID with its call site (for example, "fmfbm74g32").
 */
fun randomAppName(key: String) = "appName-$key-${Random.nextAlphanumericString(length = 8)}"

/**
 * Generates and returns a random, valid string suitable to be the "applicationId" of a
 * [FirebaseApp].
 *
 * @param key A hardcoded random string that will be incorporated into the returned string; useful
 *   for correlating the application ID with its call site (for example, "axqm2rajxv").
 */
fun randomApplicationId(key: String) = "appId-$key-${Random.nextAlphanumericString(length = 8)}"

/**
 * Generates and returns a random, valid string suitable to be the "projectId" of a [FirebaseApp].
 *
 * @param key A hardcoded random string that will be incorporated into the returned string; useful
 *   for correlating the application ID with its call site (for example, "ncdd6n863r").
 */
@Deprecated(
  "use Arb.projectId() from Arbs.kt instead",
  replaceWith =
    ReplaceWith("Arb.projectId(key).next()", "com.google.firebase.dataconnect.testutil.projectId"),
)
fun randomProjectId(key: String) = "projId-$key-${Random.nextAlphanumericString(length = 8)}"

/**
 * Generates and returns a random, valid string suitable to be a host name in [DataConnectSettings].
 *
 * @param key A hardcoded random string that will be incorporated into the returned string; useful
 *   for correlating the application ID with its call site (for example, "cxncg4zbvb").
 */
fun randomHost(key: String) = "host.$key.${Random.nextAlphanumericString(length = 8)}"

/** Generates and returns a boolean value suitable for "sslEnabled". */
fun randomSslEnabled() = Random.nextBoolean()

/**
 * Generates and returns a new [DataConnectSettings] object with random values.
 *
 * @param hostKey A value to specify to [randomHost] (for example, "wqxhf5apez").
 */
fun randomDataConnectSettings(hostKey: String) =
  DataConnectSettings(host = randomHost(hostKey), sslEnabled = randomSslEnabled())

/**
 * Generates and returns a random, valid string suitable for a "request ID".
 *
 * @param key A hardcoded random string that will be incorporated into the returned string; useful
 *   for correlating the application ID with its call site (for example, "9p6dyyr2zp").
 */
@Deprecated(
  "use Arb.requestId() from Arbs.kt instead",
  replaceWith =
    ReplaceWith("Arb.requestId(key).next()", "com.google.firebase.dataconnect.testutil.requestId"),
)
fun randomRequestId(key: String) = "requestId_${key}_${Random.nextAlphanumericString(length = 8)}"

/**
 * Generates and returns a random, valid string suitable for [OperationRef.operationName].
 *
 * @param key A hardcoded random string that will be incorporated into the returned string; useful
 *   for correlating the application ID with its call site (for example, "sc4kc7mqba").
 */
@Deprecated(
  "use Arb.requestId() from Arbs.kt instead",
  replaceWith =
    ReplaceWith(
      "Arb.operationName(key).next()",
      "com.google.firebase.dataconnect.testutil.requestId",
    ),
)
fun randomOperationName(key: String) =
  "operation_${key}_${Random.nextAlphanumericString(length = 8)}"

/**
 * Create and return a new [CoroutineScope] that behaves exactly like [TestScope.backgroundScope]
 * except that the jobs that it enqueues _are_ advanced by calls to
 * [TestCoroutineScheduler.advanceUntilIdle()].
 *
 * Normally, coroutines started by [TestScope.backgroundScope] run independently and are _not_
 * advanced by calls to [TestCoroutineScheduler.advanceUntilIdle()]. But sometimes it is _desirable_
 * that background jobs are advanced by [TestCoroutineScheduler.advanceUntilIdle()] yet maintain the
 * other qualities of coroutines registered with the `backgroundScope`, such as being automatically
 * cancelled upon test completion.
 */
fun TestScope.newBackgroundScopeThatAdvancesLikeForeground(): CoroutineScope {
  TestCoroutineScheduler
  // Find the `BackgroundWork` coroutine context element and create a new context that is the same
  // as the `backgroundScope` context but lacks the `BackgroundWork` element.
  val backgroundWorkClass = Class.forName("kotlinx.coroutines.test.BackgroundWork").kotlin
  val backgroundContextWithoutBackgroundWork =
    backgroundScope.coroutineContext.fold<CoroutineContext>(EmptyCoroutineContext) {
      newCoroutineContext,
      elem ->
      if (elem::class != backgroundWorkClass) {
        newCoroutineContext + elem
      } else {
        newCoroutineContext
      }
    }
  return CoroutineScope(
    backgroundContextWithoutBackgroundWork + Job(backgroundContextWithoutBackgroundWork[Job])
  )
}

/** Sorts the given list and makes the same transformation on this list. */
fun <T, U : Comparable<U>> List<T>.sortedParallelTo(other: List<U>): List<T> {
  require(size == other.size) {
    "size must equal other.size, but they are unequal: size=$size other.size=${other.size}"
  }
  val zippedList = other.zip(this)
  val sortedZippedList = zippedList.sortedBy { it.first }
  val (_, sortedThis) = sortedZippedList.unzip()
  return sortedThis
}
