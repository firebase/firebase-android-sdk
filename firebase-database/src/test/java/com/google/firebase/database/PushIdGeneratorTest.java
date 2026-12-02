// Copyright 2021 Google LLC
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

package com.google.firebase.database;

import static com.google.firebase.database.snapshot.ChildKey.MAX_KEY_NAME;
import static com.google.firebase.database.snapshot.ChildKey.MIN_KEY_NAME;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.google.firebase.database.core.utilities.PushIdGenerator;
import com.google.firebase.database.core.utilities.Utilities;
import com.google.firebase.database.core.utilities.Validation;
import com.google.firebase.database.core.view.QueryParams;
import com.google.firebase.database.core.view.filter.RangedFilter;
import com.google.firebase.database.snapshot.ChildKey;
import com.google.firebase.database.snapshot.EmptyNode;
import com.google.firebase.database.snapshot.KeyIndex;
import com.google.firebase.database.snapshot.NamedNode;
import com.google.firebase.database.snapshot.PriorityUtilities;
import com.google.firebase.database.snapshot.StringNode;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@org.junit.runner.RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public class PushIdGeneratorTest {

  private static final char MIN_KEY_CHAR = ' ';

  private static final char MAX_KEY_CHAR = '\uFFFF';

  private static final int MAX_KEY_LEN = 786;

  @Test
  public void testSuccessorSpecialValue() {
    assertEquals(
        Character.toString(MIN_KEY_CHAR),
        PushIdGenerator.successor(String.valueOf(Integer.MAX_VALUE)));
    assertEquals(
        MAX_KEY_NAME,
        PushIdGenerator.successor(repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN)));
    assertEquals(String.valueOf(Integer.MIN_VALUE), PushIdGenerator.successor(MIN_KEY_NAME));
    assertEquals(MAX_KEY_NAME, PushIdGenerator.successor(MAX_KEY_NAME));
    assertEquals(Character.toString(MIN_KEY_CHAR), PushIdGenerator.successor(""));
  }

  @Test
  public void testSuccessorBasic() {
    assertEquals("abc" + MIN_KEY_CHAR, PushIdGenerator.successor("abc"));
    assertEquals(
        "abd",
        PushIdGenerator.successor(
            "abc" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - "abc".length())));
    assertEquals(
        "abc" + MIN_KEY_CHAR + MIN_KEY_CHAR, PushIdGenerator.successor("abc" + MIN_KEY_CHAR));
    assertEquals(
        " " + repeat("z", MAX_KEY_LEN - 2) + "{",
        PushIdGenerator.successor(" " + repeat("z", MAX_KEY_LEN - 1)));
    assertEquals(
        "!",
        PushIdGenerator.successor(" " + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 1)));
  }

  @Test
  public void testPredecessorSpecialValue() {
    assertEquals(
        String.valueOf(Integer.MAX_VALUE),
        PushIdGenerator.predecessor(String.valueOf(MIN_KEY_CHAR)));
    assertEquals(MIN_KEY_NAME, PushIdGenerator.predecessor(String.valueOf(Integer.MIN_VALUE)));
    assertEquals(MIN_KEY_NAME, PushIdGenerator.predecessor(MIN_KEY_NAME));
    assertEquals(
        repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN),
        PushIdGenerator.predecessor(MAX_KEY_NAME));
    assertEquals(String.valueOf(Integer.MAX_VALUE), PushIdGenerator.predecessor(""));
  }

  @Test
  public void testPredecessorBasicValue() {
    assertEquals(
        "abb" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - "abc".length()),
        PushIdGenerator.predecessor("abc"));
    assertEquals("abc", PushIdGenerator.predecessor("abc" + MIN_KEY_CHAR));
    assertEquals(
        "," + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 1),
        PushIdGenerator.predecessor("-"));
  }

  @Test
  public void testDisallowedCharacterBoundaries() {
    // Pairs of (lower, upper) valid characters separated only by disallowed RTDB key characters.
    char[][] adjacentValidPairs = {
      {'"', '%'}, // skips '#' (0x23) and '$' (0x24)
      {'-', '0'}, // skips '.' (0x2E) and '/' (0x2F)
      {'Z', '\\'}, // skips '[' (0x5B)
      {'\\', '^'}, // skips ']' (0x5D)
      {'~', '\u0080'} // skips DEL (0x7F)
    };

    String maxPad = repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 2);
    for (char[] pair : adjacentValidPairs) {
      String lower = "a" + pair[0];
      String upper = "a" + pair[1];
      String lowerPadded = lower + maxPad;
      assertEquals(lowerPadded, PushIdGenerator.predecessor(upper));
      assertEquals(upper, PushIdGenerator.successor(lowerPadded));
    }
  }

  @Test
  public void testUnicodeAndSurrogatePairs() {
    // U+E000 <-> U+10FFFF (\uDBFF\uDFFF)
    String maxSurrogatePair = "\uDBFF\uDFFF";
    assertEquals(
        maxSurrogatePair + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 2),
        PushIdGenerator.predecessor("\uE000"));
    assertEquals(
        "\uE000",
        PushIdGenerator.successor(
            maxSurrogatePair + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 2)));

    // U+10000 (\uD800\uDC00) <-> U+D7FF
    String minSurrogatePair = "\uD800\uDC00";
    assertEquals(
        "\uD7FF" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 1),
        PushIdGenerator.predecessor(minSurrogatePair));
    assertEquals(
        minSurrogatePair,
        PushIdGenerator.successor(
            "\uD7FF" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 1)));

    // High surrogate carry/borrow within surrogate pair range: U+103FF <-> U+10400
    assertEquals(
        "\uD800\uDFFF" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 2),
        PushIdGenerator.predecessor("\uD801\uDC00"));
    assertEquals(
        "\uD801\uDC00",
        PushIdGenerator.successor(
            "\uD800\uDFFF" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 2)));

    // Simple low surrogate increment/decrement: U+10000 <-> U+10001
    assertEquals(
        "\uD800\uDC00" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 2),
        PushIdGenerator.predecessor("\uD800\uDC01"));
    assertEquals(
        "\uD800\uDC01",
        PushIdGenerator.successor(
            "\uD800\uDC00" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 2)));

    // Prefixed surrogate pairs (non-zero index before high surrogate).
    assertEquals(
        "abc\uD800\uDFFF" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 5),
        PushIdGenerator.predecessor("abc\uD801\uDC00"));
    assertEquals(
        "abc\uD7FF" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 4),
        PushIdGenerator.predecessor("abc\uD800\uDC00"));
    assertEquals(
        "abc\uDBFF\uDFFF" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 5),
        PushIdGenerator.predecessor("abc\uE000"));

    // Full-length key ending in U+D7FF (expands by 1 UTF-16 code unit without altering prefix).
    String prefixMaxMinus1 = repeat("a", MAX_KEY_LEN - 1);
    assertEquals(
        prefixMaxMinus1 + "\uD800\uDC00", PushIdGenerator.successor(prefixMaxMinus1 + "\uD7FF"));

    // Full-length key ending in a surrogate pair needing a high-surrogate carry.
    String prefixMaxMinus2 = repeat("a", MAX_KEY_LEN - 2);
    assertEquals(
        prefixMaxMinus2 + "\uD802\uDC00",
        PushIdGenerator.successor(prefixMaxMinus2 + "\uD801\uDFFF"));
    assertEquals(
        prefixMaxMinus2 + "\uE000", PushIdGenerator.successor(prefixMaxMinus2 + "\uDBFF\uDFFF"));

    // Full-length key ending in U+E000 (expands to length MAX_KEY_LEN + 1; must not throw).
    assertEquals(
        prefixMaxMinus1 + "\uDBFF\uDFFF", PushIdGenerator.predecessor(prefixMaxMinus1 + "\uE000"));
    assertEquals(
        prefixMaxMinus1 + "\uE000", PushIdGenerator.successor(prefixMaxMinus1 + "\uDBFF\uDFFF"));
  }

  @Test
  public void testKeysLongerThanMaxKeyLen() {
    String longKey = repeat("a", MAX_KEY_LEN + 14);
    String pred = PushIdGenerator.predecessor(longKey);
    String succ = PushIdGenerator.successor(longKey);
    assertTrue(compareKeys(pred, longKey) < 0);
    assertTrue(compareKeys(longKey, succ) < 0);
  }

  @Test
  public void testIntegerBoundaryNonIntegerKeys() {
    // Non-integer keys whose prefix without trailing MIN_KEY_CHAR parses as a 32-bit integer.
    String[][] roundTripPairs = {
      {"122" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 3), "123 "},
      {"-" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 1), "0 "},
      {"--" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 2), "-0 "},
      {"0-" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 2), "00 "},
      {"2147483646" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 10), "2147483647 "},
      {"-2147483647" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 11), "-2147483648 "},
      {"2147483647" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 10), "2147483648"},
      {"-2147483648" + repeat(Character.toString(MAX_KEY_CHAR), MAX_KEY_LEN - 11), "-2147483649"},
    };

    for (String[] pair : roundTripPairs) {
      String lower = pair[0];
      String upper = pair[1];
      assertEquals(lower, PushIdGenerator.predecessor(upper));
      assertEquals(upper, PushIdGenerator.successor(lower));
      assertTrue(compareKeys(lower, upper) < 0);
    }

    assertEquals("123 ", PushIdGenerator.predecessor("123  "));
    assertEquals("-", PushIdGenerator.predecessor("- "));
  }

  @Test
  public void testUnpairedSurrogates() {
    String prefixMaxMinus1 = repeat("a", MAX_KEY_LEN - 1);
    List<String> keysWithUnpairedSurrogates =
        Arrays.asList(
            "\uD800",
            "\uD801",
            "\uDBFF",
            "\uDC00",
            "\uDFFF",
            "a\uD800",
            "a\uDC00",
            prefixMaxMinus1 + "\uD800",
            prefixMaxMinus1 + "\uD801",
            prefixMaxMinus1 + "\uDBFF",
            prefixMaxMinus1 + "\uDC00",
            prefixMaxMinus1 + "\uDFFF");

    for (String key : keysWithUnpairedSurrogates) {
      String pred = PushIdGenerator.predecessor(key);
      String succ = PushIdGenerator.successor(key);
      Validation.validateNullableKey(pred);
      Validation.validateNullableKey(succ);
      assertTrue("Expected pred < key for " + key, compareKeys(pred, key) < 0);
      assertTrue("Expected key < succ for " + key, compareKeys(key, succ) < 0);
      assertFalse("Expected valid UTF-16 pred", hasUnpairedSurrogate(pred));
      if (key.length() >= MAX_KEY_LEN) {
        assertFalse("Expected valid UTF-16 succ", hasUnpairedSurrogate(succ));
      }
    }
  }

  @Test
  public void testInvalidKeysThrow() {
    List<String> invalidKeys =
        Arrays.asList(
            ".test", "test.", "fo$o", "[what", "ever]", "ha#sh", "/thing", "th/ing", "\u0000",
            "\u001F", "\u007F");
    for (String key : invalidKeys) {
      try {
        PushIdGenerator.predecessor(key);
        fail("Expected DatabaseException for predecessor(" + key + ")");
      } catch (DatabaseException expected) {
        // expected
      }
      try {
        PushIdGenerator.successor(key);
        fail("Expected DatabaseException for successor(" + key + ")");
      } catch (DatabaseException expected) {
        // expected
      }
    }
  }

  @Test
  public void testExhaustiveSingleCodePointOrdering() {
    String previousNonIntKey = null;

    // 1. BMP characters before surrogates (0x0020 .. 0xD7FF)
    for (int cp = 0x20; cp < 0xD800; cp++) {
      if (isDisallowedChar((char) cp)) {
        continue;
      }
      previousNonIntKey =
          verifySingleCodePointOrdering(String.valueOf((char) cp), previousNonIntKey);
    }

    // 2. Supplementary characters (0x10000 .. 0x10FFFF), which sort between 0xD7FF and 0xE000 in
    // UTF-16 code unit order.
    char[] pair = new char[2];
    for (int cp = 0x10000; cp <= 0x10FFFF; cp++) {
      Character.toChars(cp, pair, 0);
      previousNonIntKey = verifySingleCodePointOrdering(new String(pair), previousNonIntKey);
    }

    // 3. BMP characters after surrogates (0xE000 .. 0xFFFF)
    for (int cp = 0xE000; cp <= 0xFFFF; cp++) {
      previousNonIntKey =
          verifySingleCodePointOrdering(String.valueOf((char) cp), previousNonIntKey);
    }
  }

  @Test
  public void testPrefixedSurrogatePairOrdering() {
    String prefixMaxMinus2 = repeat("a", MAX_KEY_LEN - 2);
    char[] pair = new char[2];
    // Step by 0x100 so every low-surrogate 0xDC00 carry/borrow boundary is exercised.
    for (int cp = 0x10000; cp <= 0x10FFFF; cp += 0x100) {
      Character.toChars(cp, pair, 0);
      String pairStr = new String(pair);

      String prefixedKey = "abc" + pairStr;
      String pred = PushIdGenerator.predecessor(prefixedKey);
      Validation.validateNullableKey(pred);
      assertFalse(hasUnpairedSurrogate(pred));
      assertTrue(compareKeys(pred, prefixedKey) < 0);

      // Also check the U+xxxFF boundary right before each high-surrogate increment.
      Character.toChars(cp + 0xFF, pair, 0);
      String fullLenKey = prefixMaxMinus2 + new String(pair);
      String succ = PushIdGenerator.successor(fullLenKey);
      Validation.validateNullableKey(succ);
      assertFalse(hasUnpairedSurrogate(succ));
      assertTrue(compareKeys(fullLenKey, succ) < 0);
    }
  }

  @Test
  public void testRangedFilterKeyQueriesWithNonPushChars() {
    // Query: orderByKey().endBefore(" ") should include integer keys and exclude " " and strings.
    RangedFilter endBeforeSpace =
        new RangedFilter(
            QueryParams.DEFAULT_PARAMS
                .orderBy(KeyIndex.getInstance())
                .endAt(
                    new StringNode(
                        PushIdGenerator.predecessor(" "), PriorityUtilities.NullPriority()),
                    null));
    assertTrue(endBeforeSpace.matches(namedNode("-10")));
    assertTrue(endBeforeSpace.matches(namedNode("0")));
    assertTrue(endBeforeSpace.matches(namedNode(String.valueOf(Integer.MAX_VALUE))));
    assertFalse(endBeforeSpace.matches(namedNode(" ")));
    assertFalse(endBeforeSpace.matches(namedNode("!")));
    assertFalse(endBeforeSpace.matches(namedNode("a")));

    // Query: orderByKey().endBefore("-") should include " ", "!", and "," as well as integers.
    RangedFilter endBeforeHyphen =
        new RangedFilter(
            QueryParams.DEFAULT_PARAMS
                .orderBy(KeyIndex.getInstance())
                .endAt(
                    new StringNode(
                        PushIdGenerator.predecessor("-"), PriorityUtilities.NullPriority()),
                    null));
    assertTrue(endBeforeHyphen.matches(namedNode("0")));
    assertTrue(endBeforeHyphen.matches(namedNode(String.valueOf(Integer.MAX_VALUE))));
    assertTrue(endBeforeHyphen.matches(namedNode(" ")));
    assertTrue(endBeforeHyphen.matches(namedNode("!")));
    assertTrue(endBeforeHyphen.matches(namedNode(",")));
    assertFalse(endBeforeHyphen.matches(namedNode("-")));
    assertFalse(endBeforeHyphen.matches(namedNode("a")));

    // Query: orderByKey().startAfter("a") should include "a " and "a!" as well as "a-".
    RangedFilter startAfterA =
        new RangedFilter(
            QueryParams.DEFAULT_PARAMS
                .orderBy(KeyIndex.getInstance())
                .startAt(
                    new StringNode(
                        PushIdGenerator.successor("a"), PriorityUtilities.NullPriority()),
                    null));
    assertFalse(startAfterA.matches(namedNode("a")));
    assertTrue(startAfterA.matches(namedNode("a ")));
    assertTrue(startAfterA.matches(namedNode("a!")));
    assertTrue(startAfterA.matches(namedNode("a-")));
    assertTrue(startAfterA.matches(namedNode("b")));

    // Query: orderByKey().endBefore("123 ") should include integers and non-integers < "123 ".
    RangedFilter endBefore123Space =
        new RangedFilter(
            QueryParams.DEFAULT_PARAMS
                .orderBy(KeyIndex.getInstance())
                .endAt(
                    new StringNode(
                        PushIdGenerator.predecessor("123 "), PriorityUtilities.NullPriority()),
                    null));
    assertTrue(endBefore123Space.matches(namedNode("123")));
    assertTrue(endBefore123Space.matches(namedNode("200")));
    assertTrue(endBefore123Space.matches(namedNode(String.valueOf(Integer.MAX_VALUE))));
    assertTrue(endBefore123Space.matches(namedNode(" ")));
    assertTrue(endBefore123Space.matches(namedNode("122z")));
    assertFalse(endBefore123Space.matches(namedNode("123 ")));
    assertFalse(endBefore123Space.matches(namedNode("123!")));
  }

  private static String verifySingleCodePointOrdering(String key, String previousNonIntKey) {
    String pred = PushIdGenerator.predecessor(key);
    String succ = PushIdGenerator.successor(key);

    Validation.validateNullableKey(pred);
    Validation.validateNullableKey(succ);
    assertFalse("Unpaired surrogate in predecessor", hasUnpairedSurrogate(pred));
    assertFalse("Unpaired surrogate in successor", hasUnpairedSurrogate(succ));

    assertTrue("Expected predecessor(key) < key", compareKeys(pred, key) < 0);
    assertTrue("Expected key < successor(key)", compareKeys(key, succ) < 0);

    if (Utilities.tryParseInt(key) == null) {
      if (previousNonIntKey != null) {
        assertTrue(
            "Expected previousNonIntKey <= predecessor(key)",
            compareKeys(previousNonIntKey, pred) <= 0);
        assertTrue(
            "Expected successor(previousNonIntKey) <= key",
            compareKeys(PushIdGenerator.successor(previousNonIntKey), key) <= 0);
      }
      return key;
    }
    return previousNonIntKey;
  }

  private static NamedNode namedNode(String key) {
    return new NamedNode(ChildKey.fromString(key), EmptyNode.Empty());
  }

  private static int compareKeys(String left, String right) {
    return toChildKey(left).compareTo(toChildKey(right));
  }

  private static ChildKey toChildKey(String key) {
    if (key.equals(MIN_KEY_NAME)) {
      return ChildKey.getMinName();
    }
    if (key.equals(MAX_KEY_NAME)) {
      return ChildKey.getMaxName();
    }
    return ChildKey.fromString(key);
  }

  private static boolean isDisallowedChar(char c) {
    return c < 0x20 || c == '#' || c == '$' || c == '.' || c == '/' || c == '[' || c == ']'
        || c == 0x7F;
  }

  private static boolean hasUnpairedSurrogate(String s) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (Character.isHighSurrogate(c)) {
        if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) {
          return true;
        }
        i++;
      } else if (Character.isLowSurrogate(c)) {
        return true;
      }
    }
    return false;
  }

  private static String repeat(String str, int repeat) {
    // Copied from
    // https://github.com/codehaus-plexus/plexus-utils/blob/master/src/main/java/org/codehaus/plexus/util/StringUtils.java.
    StringBuilder buffer = new StringBuilder(repeat * str.length());
    for (int i = 0; i < repeat; i++) {
      buffer.append(str);
    }
    return buffer.toString();
  }
}
