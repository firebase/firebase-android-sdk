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

package com.google.firebase.database.core.utilities;

import static com.google.firebase.database.core.utilities.Utilities.hardAssert;
import static com.google.firebase.database.core.utilities.Utilities.tryParseInt;

import com.google.firebase.database.snapshot.ChildKey;
import java.util.Arrays;
import java.util.Random;

public class PushIdGenerator {

  private static final String PUSH_CHARS =
      "-0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ_abcdefghijklmnopqrstuvwxyz";

  private static final char MIN_KEY_CHAR = ' ';

  private static final char MAX_KEY_CHAR = '\uFFFF';

  private static final int MAX_KEY_LEN = 786;

  private static final Random randGen = new Random();

  private static long lastPushTime = 0L;

  private static final int[] lastRandChars = new int[12];

  public static synchronized String generatePushChildName(long now) {
    boolean duplicateTime = (now == lastPushTime);
    lastPushTime = now;

    char[] timeStampChars = new char[8];
    StringBuilder result = new StringBuilder(20);
    for (int i = 7; i >= 0; i--) {
      timeStampChars[i] = PUSH_CHARS.charAt((int) (now % 64));
      now = now / 64;
    }
    hardAssert(now == 0);

    result.append(timeStampChars);

    if (!duplicateTime) {
      for (int i = 0; i < 12; i++) {
        lastRandChars[i] = randGen.nextInt(64);
      }
    } else {
      incrementArray();
    }
    for (int i = 0; i < 12; i++) {
      result.append(PUSH_CHARS.charAt(lastRandChars[i]));
    }
    hardAssert(result.length() == 20);
    return result.toString();
  }

  // `key` is assumed to be non-empty.
  public static final String predecessor(String key) {
    Validation.validateNullableKey(key);
    if (key.equals(ChildKey.MIN_KEY_NAME)) {
      return ChildKey.MIN_KEY_NAME;
    }
    if (key.equals(ChildKey.MAX_KEY_NAME)) {
      return repeat(MAX_KEY_CHAR, MAX_KEY_LEN);
    }
    Integer num = tryParseInt(key);
    if (num != null) {
      if (num == Integer.MIN_VALUE) {
        return ChildKey.MIN_KEY_NAME;
      }
      return String.valueOf(num - 1);
    }
    if (key.isEmpty()) {
      return String.valueOf(Integer.MAX_VALUE);
    }
    StringBuilder next = new StringBuilder(key);
    if (next.charAt(next.length() - 1) == MIN_KEY_CHAR) {
      if (next.length() == 1) {
        return String.valueOf(Integer.MAX_VALUE);
      }
      // If the last character is the smallest possible character, then the next
      // smallest string is the prefix of `key` without it, unless that prefix parses
      // as a 32-bit integer (in which case it sorts in the integer section, before all
      // non-integer keys).
      String prefix = next.substring(0, next.length() - 1);
      if (tryParseInt(prefix) == null) {
        return prefix;
      }
      // The prefix is an integer key (ending in '0'..'9'), so drop the trailing MIN_KEY_CHAR
      // and fall through to decrement its last digit and pad with MAX_KEY_CHAR.
      next.setLength(next.length() - 1);
    }
    // Replace the last character with its immediate predecessor, and fill the
    // suffix of the key with MAX_KEY_CHAR. This is the lexicographically largest
    // possible key smaller than `key`.
    decrementLastChar(next);
    if (next.length() < MAX_KEY_LEN) {
      char[] padding = new char[MAX_KEY_LEN - next.length()];
      Arrays.fill(padding, MAX_KEY_CHAR);
      next.append(padding);
    }
    return next.toString();
  }

  public static final String successor(String key) {
    Validation.validateNullableKey(key);
    if (key.equals(ChildKey.MIN_KEY_NAME)) {
      return String.valueOf(Integer.MIN_VALUE);
    }
    if (key.equals(ChildKey.MAX_KEY_NAME)) {
      return ChildKey.MAX_KEY_NAME;
    }
    Integer num = tryParseInt(key);
    if (num != null) {
      if (num == Integer.MAX_VALUE) {
        // See https://firebase.google.com/docs/database/web/lists-of-data#data-order
        return String.valueOf(MIN_KEY_CHAR);
      }
      return String.valueOf(num + 1);
    }
    StringBuilder next = new StringBuilder(key);

    if (next.length() < MAX_KEY_LEN) {
      // If this key doesn't have all possible character slots filled,
      // the lexicographical successor is the same string with the smallest
      // possible character appended to the end.
      next.append(MIN_KEY_CHAR);
      return next.toString();
    }

    int i = next.length() - 1;
    while (i >= 0 && next.charAt(i) == MAX_KEY_CHAR) {
      i--;
    }

    // `successor` was called on the lexicographically largest possible key, so return the
    // maxName, which sorts larger than all keys.
    if (i == -1) {
      return ChildKey.MAX_KEY_NAME;
    }

    // `i` now points to the last character in `key` that is < MAX_KEY_CHAR,
    // where all characters in `key.substring(i + 1, key.length)` are MAX_KEY_CHAR.
    // The lexicographical successor is attained by incrementing this character, and
    // returning the prefix of `key` up to and including it.
    next.setLength(i + 1);
    incrementLastChar(next);

    String result = next.toString();
    // If incrementing and truncating produced a string that parses as a 32-bit integer,
    // that string sorts in the integer section (before all non-integer keys), so the
    // smallest non-integer key after `key` is `result + MIN_KEY_CHAR`.
    if (tryParseInt(result) != null) {
      return result + MIN_KEY_CHAR;
    }
    return result;
  }

  /**
   * Replaces the last character (or surrogate pair) of {@code next} with its immediate predecessor
   * in UTF-16 code unit order among valid Realtime Database key characters.
   */
  private static void decrementLastChar(StringBuilder next) {
    int i = next.length() - 1;
    char c = next.charAt(i);

    if (Character.isLowSurrogate(c)) {
      if (i > 0 && Character.isHighSurrogate(next.charAt(i - 1))) {
        if (c > Character.MIN_LOW_SURROGATE) {
          next.setCharAt(i, (char) (c - 1));
        } else {
          char high = next.charAt(i - 1);
          if (high > Character.MIN_HIGH_SURROGATE) {
            next.setCharAt(i - 1, (char) (high - 1));
            next.setCharAt(i, Character.MAX_LOW_SURROGATE);
          } else {
            // U+10000 (\uD800\uDC00) -> U+D7FF (\uD7FF).
            next.replace(i - 1, i + 1, String.valueOf((char) (Character.MIN_HIGH_SURROGATE - 1)));
          }
        }
      } else {
        // Unpaired low surrogate: the largest valid UTF-16 character smaller than `c` is
        // U+10FFFF (\uDBFF\uDFFF).
        next.replace(
            i,
            i + 1,
            new String(new char[] {Character.MAX_HIGH_SURROGATE, Character.MAX_LOW_SURROGATE}));
      }
      return;
    }

    if (Character.isHighSurrogate(c)) {
      // Unpaired high surrogate at the end of the key.
      if (c > Character.MIN_HIGH_SURROGATE) {
        next.replace(
            i, i + 1, new String(new char[] {(char) (c - 1), Character.MAX_LOW_SURROGATE}));
      } else {
        next.setCharAt(i, (char) (Character.MIN_HIGH_SURROGATE - 1));
      }
      return;
    }

    if (c == Character.MAX_LOW_SURROGATE + 1) {
      // U+E000 -> U+10FFFF (\uDBFF\uDFFF), which sorts immediately before U+E000 in UTF-16.
      next.replace(
          i,
          i + 1,
          new String(new char[] {Character.MAX_HIGH_SURROGATE, Character.MAX_LOW_SURROGATE}));
      return;
    }

    char minusOne = (char) (c - 1);
    switch (minusOne) {
      case '#': // 0x23
      case '$': // 0x24
        minusOne = '"'; // 0x22
        break;
      case '.': // 0x2E
      case '/': // 0x2F
        minusOne = '-'; // 0x2D
        break;
      case '[': // 0x5B
        minusOne = 'Z'; // 0x5A
        break;
      case ']': // 0x5D
        minusOne = '\\'; // 0x5C
        break;
      case 0x7F: // DEL control character
        minusOne = '~'; // 0x7E
        break;
      default:
        break;
    }
    next.setCharAt(i, minusOne);
  }

  /**
   * Replaces the last character (or surrogate pair) of {@code next} with its immediate successor in
   * UTF-16 code unit order among valid Realtime Database key characters.
   */
  private static void incrementLastChar(StringBuilder next) {
    int i = next.length() - 1;
    char c = next.charAt(i);

    if (Character.isLowSurrogate(c)) {
      if (i > 0 && Character.isHighSurrogate(next.charAt(i - 1))) {
        if (c < Character.MAX_LOW_SURROGATE) {
          next.setCharAt(i, (char) (c + 1));
        } else {
          char high = next.charAt(i - 1);
          if (high < Character.MAX_HIGH_SURROGATE) {
            next.setCharAt(i - 1, (char) (high + 1));
            next.setCharAt(i, Character.MIN_LOW_SURROGATE);
          } else {
            // U+10FFFF (\uDBFF\uDFFF) -> U+E000 (\uE000).
            next.replace(i - 1, i + 1, String.valueOf((char) (Character.MAX_LOW_SURROGATE + 1)));
          }
        }
      } else {
        // Unpaired low surrogate: the smallest valid UTF-16 character greater than `c` is U+E000.
        next.setCharAt(i, (char) (Character.MAX_LOW_SURROGATE + 1));
      }
      return;
    }

    if (Character.isHighSurrogate(c)) {
      // Unpaired high surrogate (followed only by MAX_KEY_CHAR or end of key).
      if (c < Character.MAX_HIGH_SURROGATE) {
        next.replace(
            i, i + 1, new String(new char[] {(char) (c + 1), Character.MIN_LOW_SURROGATE}));
      } else {
        next.setCharAt(i, (char) (Character.MAX_LOW_SURROGATE + 1));
      }
      return;
    }

    if (c == Character.MIN_HIGH_SURROGATE - 1) {
      // U+D7FF -> U+10000 (\uD800\uDC00), which sorts immediately after U+D7FF in UTF-16.
      next.replace(
          i,
          i + 1,
          new String(new char[] {Character.MIN_HIGH_SURROGATE, Character.MIN_LOW_SURROGATE}));
      return;
    }

    char plusOne = (char) (c + 1);
    switch (plusOne) {
      case '#': // 0x23
      case '$': // 0x24
        plusOne = '%'; // 0x25
        break;
      case '.': // 0x2E
      case '/': // 0x2F
        plusOne = '0'; // 0x30
        break;
      case '[': // 0x5B
        plusOne = '\\'; // 0x5C
        break;
      case ']': // 0x5D
        plusOne = '^'; // 0x5E
        break;
      case 0x7F: // DEL control character
        plusOne = 0x80;
        break;
      default:
        break;
    }
    next.setCharAt(i, plusOne);
  }

  private static String repeat(char c, int count) {
    char[] chars = new char[count];
    Arrays.fill(chars, c);
    return new String(chars);
  }

  private static void incrementArray() {
    for (int i = 11; i >= 0; i--) {
      if (lastRandChars[i] != 63) {
        lastRandChars[i] = lastRandChars[i] + 1;
        return;
      }
      lastRandChars[i] = 0;
    }
  }
}
