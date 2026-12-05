/*
 * Licensed to Julian Hyde under one or more contributor license
 * agreements.  See the NOTICE file distributed with this work
 * for additional information regarding copyright ownership.
 * Julian Hyde licenses this file to you under the Apache
 * License, Version 2.0 (the "License"); you may not use this
 * file except in compliance with the License.  You may obtain a
 * copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 * either express or implied.  See the License for the specific
 * language governing permissions and limitations under the
 * License.
 */
package net.hydromatic.morel.parse;

import static com.google.common.base.Preconditions.checkArgument;
import static java.lang.String.format;

import com.google.common.collect.ImmutableSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.hydromatic.morel.ast.Pos;
import org.jspecify.annotations.Nullable;

/** Utilities for parsing. */
public final class Parsers {
  private Parsers() {}

  private static final Pattern LEXICAL_POS =
      Pattern.compile("line (\\d+), column (\\d+)");

  /**
   * Returns the position embedded in a lexical-error message (e.g. "Lexical
   * error at line 1, column 25"), adjusted by {@code lineOffset}, or {@link
   * Pos#ZERO} if the message contains no position.
   */
  public static Pos lexicalPos(
      @Nullable String message, String file, int lineOffset) {
    if (message != null) {
      final Matcher matcher = LEXICAL_POS.matcher(message);
      if (matcher.find()) {
        final int line = Integer.parseInt(matcher.group(1)) - lineOffset;
        final int column = Integer.parseInt(matcher.group(2));
        return new Pos(file, line, column, line, column);
      }
    }
    return Pos.ZERO;
  }

  /**
   * Returns a parse-error message (e.g. "Lexical error at line 10, column 3"),
   * with each line number adjusted by {@code lineOffset}, so that it counts
   * from the start of the statement.
   */
  public static @Nullable String relativize(
      @Nullable String message, int lineOffset) {
    if (message == null || lineOffset == 0) {
      return message;
    }
    final Matcher matcher = LEXICAL_POS.matcher(message);
    final StringBuffer buf = new StringBuffer();
    while (matcher.find()) {
      final int line = Integer.parseInt(matcher.group(1)) - lineOffset;
      matcher.appendReplacement(
          buf, format("line %d, column %s", line, matcher.group(2)));
    }
    matcher.appendTail(buf);
    return buf.toString();
  }

  /** Characters that may make up a symbolic identifier, such as {@code <=}. */
  private static final String SYMBOLIC_CHARS = "!%&$#+-/:<=>?@\\~^|*";

  /**
   * Keyword tokens that are not reserved. {@code all}, {@code lenient} and
   * {@code or} are keywords only inside a record modifier, where no identifier
   * can occur; everywhere else they are ordinary identifiers, so they need no
   * back-ticks and are absent from {@link #RESERVED_WORDS}.
   */
  public static final Set<String> NON_RESERVED_KEYWORDS =
      ImmutableSet.of("all", "lenient", "or");

  /**
   * Reserved words. These cannot be used as identifiers unless quoted with
   * back-ticks, so {@link #appendId} quotes them. Together with {@link
   * #NON_RESERVED_KEYWORDS} these are the keyword tokens in {@code
   * MorelParser.jj}.
   */
  public static final Set<String> RESERVED_WORDS =
      ImmutableSet.of(
          "and",
          "andalso",
          "as",
          "asOpt",
          "case",
          "check",
          "compute",
          "current",
          "datatype",
          "distinct",
          "div",
          "elem",
          "elements",
          "else",
          "end",
          "eqtype",
          "except",
          "exception",
          "exists",
          "extend",
          "fn",
          "forall",
          "from",
          "full",
          "fun",
          "group",
          "if",
          "implies",
          "in",
          "inst",
          "intersect",
          "into",
          "join",
          "left",
          "let",
          "mod",
          "notelem",
          "o",
          "of",
          "on",
          "op",
          "order",
          "ordinal",
          "orelse",
          "over",
          "raise",
          "rec",
          "remove",
          "rename",
          "replace",
          "require",
          "right",
          "sig",
          "signature",
          "skip",
          "take",
          "then",
          "through",
          "type",
          "typeof",
          "type_string",
          "union",
          "unorder",
          "val",
          "where",
          "with",
          "yield",
          "yieldAll");

  /**
   * Given quoted identifier {@code `abc`} returns {@code abc}. Converts any
   * doubled back-ticks to a single back-tick. Assumes there are no single
   * back-ticks.
   */
  public static String unquoteIdentifier(String s) {
    checkArgument(s.length() >= 2);
    checkArgument(s.charAt(0) == '`');
    checkArgument(s.charAt(s.length() - 1) == '`');
    s = s.substring(1, s.length() - 1);
    return s.replace("``", "`");
  }

  /**
   * Given quoted string {@code "abc"} returns {@code abc}; {@code "\t"} returns
   * the tab character; {@code "\^A"} returns character 1; {@code "\255"}
   * returns character 255.
   */
  public static String unquoteString(String s) {
    checkArgument(s.length() >= 2);
    checkArgument(s.charAt(0) == '"');
    checkArgument(s.charAt(s.length() - 1) == '"');
    s = s.substring(1, s.length() - 1);
    if (!s.contains("\\")) {
      // There are no escaped characters. Take the quick route.
      return s;
    }
    final StringParser p = new StringParser(s);
    final StringBuilder b = new StringBuilder();
    while (p.i < p.s.length()) {
      final int c = p.parseChar();
      if (c >= 0) {
        b.append((char) c);
      }
    }
    return b.toString();
  }

  /**
   * Given quoted char literal {@code #"a"} returns its unquoted content, {@code
   * "a"}. The content is usually one character, but may be empty ({@code #""})
   * or several ({@code #"ab"}); {@link
   * net.hydromatic.morel.compile.TypeResolver} rejects a constant that is not
   * exactly one character. Escape sequences are expanded as in a string.
   */
  public static String unquoteCharLiteral(String s) {
    checkArgument(s.length() >= 3);
    checkArgument(s.charAt(0) == '#');
    checkArgument(s.charAt(1) == '"');
    checkArgument(s.charAt(s.length() - 1) == '"');
    s = s.substring(2, s.length() - 1);
    final StringParser p = new StringParser(s);
    final StringBuilder b = new StringBuilder();
    while (p.i < p.s.length()) {
      final int c = p.parseChar();
      if (c >= 0) {
        b.append((char) c);
      }
    }
    return b.toString();
  }

  /** Given string {@code "a"} returns {@code a}. */
  public static @Nullable Character fromString(String s) {
    if (s.isEmpty()) {
      return null;
    }
    final StringParser p = new StringParser(s);
    final int c = p.parseChar();
    return c < 0 ? null : (Character) (char) c;
  }

  /**
   * Converts a character to how it appears in a character literal.
   *
   * <p>For example, '{@code a}' becomes '{@code #"a"}' and therefore {@code
   * charToString('a')} returns "a". Character 0 becomes {@code "\\^@"}.
   * Character 255 becomes {@code "\\255"}. Character 9 becomes {@code "\t"}.
   *
   * <p>Inverse of {@link #unquoteCharLiteral}.
   */
  public static String charToString(char c) {
    switch (c) {
        // Alert (ASCII 0x07) "\\a"
        // Backspace (ASCII 0x08) "\\b"
        // Horizontal tab (ASCII 0x09) "\\t"
        // Linefeed or newline (ASCII 0x0A) "\\n"
        // Vertical tab (ASCII 0x0B) "\\v"
        // Form feed (ASCII 0x0C) "\\f"
        // Carriage return (ASCII 0x0D) "\\r"
      case 7:
        return "\\a";
      case 8:
        return "\\b";
      case 9:
        return "\\t";
      case 10:
        return "\\n";
      case 11:
        return "\\v";
      case 12:
        return "\\f";
      case 13:
        return "\\r";
      case 34:
        // Double-quote requires escape
        return "\\\"";
      case 92:
        // Backslash requires escape
        return "\\\\";
      default:
        if (c < 32) {
          // chr(0) = "\\^@", chr(1) = "\\^A", ..., chr(31) = "\\^_".
          return "\\^" + (char) (c + 64);
        } else if (c >= 127 && c < 256) {
          return "\\" + (int) c;
        } else {
          return String.valueOf(c);
        }
    }
  }

  /**
   * Converts an internal string to a string using Standard ML escapes,
   * appending to a builder.
   */
  public static void stringToString(String s, StringBuilder b) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      b.append(charToString(c));
    }
  }

  /** Converts an internal string to a string using Standard ML escapes. */
  public static String stringToString(String s) {
    if (!requiresEscape(s)) {
      return s;
    }
    final StringBuilder b = new StringBuilder();
    stringToString(s, b);
    return b.toString();
  }

  private static boolean requiresEscape(String s) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c < 32 || c == '"' || c == '\\' || c > 127) {
        // Control characters, double-quote, backslash, non-ASCII require escape
        return true;
      }
    }
    return false;
  }

  /**
   * Returns the length of the opening fence of a raw string literal starting at
   * {@code pos}: 2 for "{|", or 2 + n for "{id|" where the tag has n
   * characters, each a lower-case letter or underscore; or 0 if there is no raw
   * literal there.
   */
  public static int rawFenceLength(String s, int pos) {
    if (pos >= s.length() || s.charAt(pos) != '{') {
      return 0;
    }
    int i = pos + 1;
    while (i < s.length() && isTagChar(s.charAt(i))) {
      i++;
    }
    if (i < s.length() && s.charAt(i) == '|') {
      return i + 1 - pos;
    }
    return 0;
  }

  /**
   * Returns whether a character may appear in a raw literal's tag: a lower-case
   * letter {@code a} to {@code z}, or an underscore.
   */
  private static boolean isTagChar(char c) {
    return c >= 'a' && c <= 'z' || c == '_';
  }

  /**
   * Returns the position just after the closing fence of the raw string literal
   * that starts at {@code pos}; if the literal is not closed, returns a
   * position beyond the end of the string.
   */
  public static int rawEnd(String s, int pos) {
    final int fence = rawFenceLength(s, pos);
    final String closing = "|" + s.substring(pos + 1, pos + fence - 1) + "}";
    final int i = s.indexOf(closing, pos + fence);
    return i < 0 ? s.length() + 1 : i + closing.length();
  }

  /**
   * Returns whether a string should be written as a raw literal.
   *
   * <p>It should if it contains at least {@code minNewlines} newlines, and is
   * safe to write raw: every character is a newline or printable ASCII (no tab,
   * carriage return, control character or non-ASCII character, which would be
   * invisible or fragile), and no newline follows a space (which would be
   * invisible, and easily lost by editors). A space at the very end is fine,
   * because the closing fence follows it.
   *
   * <p>If {@code minNewlines} is 0, a string with no newlines may be written
   * raw; if it is negative, no string is.
   *
   * @param s String
   * @param minNewlines Minimum number of newlines; negative means never
   */
  public static boolean shouldWriteRaw(String s, int minNewlines) {
    if (minNewlines < 0) {
      return false;
    }
    int newlineCount = 0;
    for (int i = 0; i < s.length(); i++) {
      final char c = s.charAt(i);
      if (c == '\n') {
        if (i > 0 && s.charAt(i - 1) == ' ') {
          return false;
        }
        ++newlineCount;
      } else if (c < ' ' || c > '~') {
        return false;
      }
    }
    return newlineCount >= minNewlines;
  }

  /**
   * Writes a string as a raw literal whose fences do not occur in it.
   *
   * <p>If the content's second line starts with a space, the content starts on
   * the line after the opening fence, so that its lines line up; the tag then
   * starts with "_", which tells the reader to discard the newline after the
   * fence: the literal reads "{_|", a newline, the content, "|_}". Otherwise
   * the content starts right after the opening fence, "{|", and every newline
   * in the literal is content.
   */
  public static String rawLiteral(String content) {
    final boolean nextLine = startsOnNextLine(content);
    final String prefix = nextLine ? "_" : "";
    String tag = prefix;
    for (int i = 1; content.contains("|" + tag + "}"); i++) {
      tag = prefix + identifier(i);
    }
    return "{" + tag + "|" + (nextLine ? "\n" : "") + content + "|" + tag + "}";
  }

  /**
   * Returns whether a raw literal's content starts on the line after the
   * opening fence: when its second line starts with a space, so that the lines
   * line up.
   */
  private static boolean startsOnNextLine(String content) {
    final int i = content.indexOf('\n');
    return i > 0 && i + 1 < content.length() && content.charAt(i + 1) == ' ';
  }

  /** Returns the i-th identifier in the sequence a, b, ..., z, aa, ab, ... */
  private static String identifier(int i) {
    final StringBuilder b = new StringBuilder();
    for (; i > 0; i = (i - 1) / 26) {
      b.append((char) ('a' + (i - 1) % 26));
    }
    return b.reverse().toString();
  }

  /**
   * Appends an identifier or label, enclosing it in back-ticks if necessary
   * (because it is a reserved word, or is not an alphanumeric identifier, a
   * numeric label or a symbolic identifier).
   */
  public static StringBuilder appendId(StringBuilder buf, String id) {
    if (RESERVED_WORDS.contains(id) || !isPlainId(id)) {
      return buf.append("`").append(id.replace("`", "``")).append("`");
    } else {
      return buf.append(id);
    }
  }

  /**
   * Returns whether a name can be written without back-ticks: an alphanumeric
   * identifier such as {@code x1'}, a numeric label such as {@code 2}, or a
   * symbolic identifier such as {@code <=}. Allows {@code $} in an alphanumeric
   * identifier, for names that Morel generates, such as {@code v$0} and {@code
   * $r}.
   */
  private static boolean isPlainId(String id) {
    if (id.isEmpty()) {
      return false;
    }
    final char c0 = id.charAt(0);
    if (Character.isLetter(c0)
        || c0 == '$' && id.length() > 1 && Character.isLetter(id.charAt(1))) {
      return id.chars()
          .allMatch(
              c ->
                  Character.isLetterOrDigit(c)
                      || c == '_'
                      || c == '\''
                      || c == '$');
    }
    if (c0 >= '1' && c0 <= '9') {
      return id.chars().allMatch(c -> c >= '0' && c <= '9');
    }
    return id.chars().allMatch(c -> SYMBOLIC_CHARS.indexOf(c) >= 0);
  }

  /**
   * Appends a record selector, such as {@code #deptno} or {@code #1}. If the
   * label is not composed of letters, digits, underscores and primes (for
   * example, if it is an operator such as {@code *}), encloses it in
   * back-ticks, as in {@code #`*`}.
   */
  public static StringBuilder appendSelector(StringBuilder buf, String label) {
    buf.append('#');
    if (isPlainLabel(label)) {
      return buf.append(label);
    }
    return buf.append('`').append(label.replace("`", "``")).append('`');
  }

  /**
   * Returns whether a label can follow {@code #} without quoting; that is,
   * whether it is non-empty and composed of letters, digits, underscores and
   * primes.
   */
  private static boolean isPlainLabel(String label) {
    if (label.isEmpty()) {
      return false;
    }
    for (int i = 0; i < label.length(); i++) {
      final char c = label.charAt(i);
      if (!Character.isLetterOrDigit(c) && c != '_' && c != '\'') {
        return false;
      }
    }
    return true;
  }

  static class StringParser {
    final String s;
    int i = 0;

    StringParser(String s) {
      this.s = s;
    }

    /**
     * Parses a single character in a string literal or character literal.
     * Advances {@code i} to the next character in the string. Returns -1 if
     * there is no character: the escape was a line continuation, and it ended
     * the string.
     */
    int parseChar() {
      final char c = s.charAt(i++);
      if (c != '\\') {
        return c;
      }
      if (i >= s.length()) {
        throw new RuntimeException("illegal escape; no character after \\");
      }
      final char c2 = s.charAt(i++);
      switch (c2) {
        case '"':
        case '\\':
          // Escaped double-quote or backslash
          return c2;

        case '\r':
        case '\n':
          // Line continuation: a backslash at the end of a line. The newline
          // (or carriage return and newline) and the spaces and tabs that
          // begin the next line are ignored.
          if (c2 == '\r' && i < s.length() && s.charAt(i) == '\n') {
            i++;
          }
          while (i < s.length()
              && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
            i++;
          }
          return i < s.length() ? parseChar() : -1;

        case 'a':
          // Alert (ASCII 0x07) "\\a"
          return '\u0007';

        case 'b':
          // Backspace (ASCII 0x08) "\\b"
          return '\b';

        case 't':
          // Horizontal tab (ASCII 0x09) "\\t"
          return '\t';

        case 'n':
          // Linefeed or newline (ASCII 0x0A) "\\n"
          return '\n';

        case 'v':
          // Vertical tab (ASCII 0x0B) "\\v"
          return '\u000B';

        case 'f':
          // Form feed (ASCII 0x0C) "\\f"
          return '\f';

        case 'r':
          // Carriage return (ASCII 0x0D) "\\r"
          return '\r';

        case '0':
        case '1':
        case '2':
        case '3':
        case '4':
        case '5':
        case '6':
        case '7':
        case '8':
        case '9':
          if (i + 2 <= s.length()) {
            final char c3 = s.charAt(i++);
            final char c4 = s.charAt(i++);
            if (c3 >= '0' && c3 <= '9' && c4 >= '0' && c4 <= '9') {
              // Characters "0123456789" are contiguous.
              // 0 = 48, 1 = 49, ..., 9 = 57.
              int d2 = c2 - '0';
              int d3 = c3 - '0';
              int d4 = c4 - '0';
              return (char) (d2 * 100 + d3 * 10 + d4);
            }
          }
          throw new RuntimeException(
              "illegal control escape; too few digits after ^");

        case '^':
          if (i >= s.length()) {
            throw new RuntimeException(
                "illegal control escape; no character after ^");
          }
          final char c3 = s.charAt(i++);
          if (c3 >= '@' && c3 <= '_') {
            // Characters "@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\]^_" are contiguous.
            // @ = 64, A = 65, ..., Z = 90, \ = 91, ] = 92, ^ = 93, _ = 94.
            return (char) (c3 - '@');
          }
          throw new RuntimeException(
              "illegal control escape; "
                  + "must be one of @ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_");

        default:
          throw new RuntimeException(
              "illegal escape; invalid character after \\");
      }
    }
  }
}

// End Parsers.java
