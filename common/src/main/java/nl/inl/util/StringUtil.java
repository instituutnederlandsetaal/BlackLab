package nl.inl.util;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;

import com.ibm.icu.text.Normalizer2;

/**
 * A collection of String-related utility methods and regular expression
 * patterns.
 */
public final class StringUtil {
    /** nbsp character (decimal 160 = hex A0) */
    public static final char CHAR_NON_BREAKING_SPACE = '\u00A0';

    public static final char CHAR_EM_SPACE = '\u2003';

    /** zero-width space character */
    public static final char CHAR_ZERO_WIDTH_SPACE = '\u200b';

    public static final char CHAR_SOFT_HYPHEN = '\u00AD';

    public static final char CHAR_DELETE = '\u007F';

    /** Matches one or more whitespace characters. */
    public static final String REGEX_WHITESPACE = "[\\p{javaSpaceChar}\n]+";

    /** Matches one or more whitespace characters. */
    private static final Pattern PATT_WHITESPACE = Pattern.compile(REGEX_WHITESPACE);

    /** Matches any value */
    public static final String REGEX_ANY_VALUE = ".*";

    /** Matches any value */
    public static final Pattern PATT_ANY_VALUE = Pattern.compile(REGEX_ANY_VALUE);

    /** Matches any non-empty value */
    public static final String REGEX_ANY_NON_EMPTY_VALUE = ".+";

    private StringUtil() {
    }

    /** Any characters that should be escaped when constructing a Java regular expression matching a value */
    private static final Pattern PATT_REGEX_CHARACTERS_JAVA =   Pattern.compile("([|\\\\?*+()<\\[\\]{}.!>\\-=^$])");

    /** Any characters that should be escaped when constructing a Lucene regular expression matching a value.
        (compared to Java, doesn't escape !&gt;-=^$) but does escape &quot;) */
    private static final Pattern PATT_REGEX_CHARACTERS_LUCENE = Pattern.compile("([|\\\\?*+()<\\[\\]{}.\"#@&])");

    /**
     * Escape regex special characters
     * 
     * (Pattern.quote() also does this, but this method is needed if you use a different regex
     *  engine from Java's, such as with Lucene)
     *
     * @param termStr the string to escape characters in
     * @return the escaped string
     */
    public static String escapeLuceneRegexCharacters(String termStr) {
        return PATT_REGEX_CHARACTERS_LUCENE.matcher(termStr).replaceAll("\\\\$1");
    }

    /**
     * Check if a string contains any regex special characters
     *
     * @param relClass the string to check
     * @return true if it contains regex special characters
     */
    public static boolean containsRegexCharacters(String relClass) {
        Matcher m = PATT_REGEX_CHARACTERS_LUCENE.matcher(relClass);
        return m.find();
    }


    /**
     * Escape regex special characters
     *
     * (Pattern.quote() also does this, but this method is needed if you use a different regex
     *  engine from Java's, such as with Lucene)
     *
     * @param termStr the string to escape characters in
     * @return the escaped string
     */
    public static String escapeJavaRegexCharacters(String termStr) {
        return PATT_REGEX_CHARACTERS_JAVA.matcher(termStr).replaceAll("\\\\$1");
    }

    public static final Pattern PATT_LEADING_OR_TRAILING_WHITESPACE = Pattern.compile("(^\\p{javaSpaceChar}+)|(\\p{javaSpaceChar}+$)");

    /** Trim any Java space characters from start and end of string.
     *
     * Contrary to String.trim() this trims all space characters
     * ({@link Character#isSpaceChar(char)}), not "codepoint 32 and below".
     *
     * @param s the string to trim
     * @return the trimmed string
     */
    public static String trimWhitespace(String s) {
        return PATT_LEADING_OR_TRAILING_WHITESPACE.matcher(s).replaceAll("");
    }

    /**
     * Replace adjacent whitespace characters with a single space
     *
     * @param s source string
     * @return the result
     */
    public static String normalizeWhitespace(String s) {
        return PATT_WHITESPACE.matcher(s).replaceAll(" ");
    }

    /** Some common accented characters and ligatures that are not decomposed by Normalizer2. */
    private static final Map<Character, String> MANUALLY_DECOMPOSE_CHARS = new HashMap<>();

    static {
        // Some common accented characters and ligatures that are not decomposed by Normalizer2.
        MANUALLY_DECOMPOSE_CHARS.put('Ł', "L");
        MANUALLY_DECOMPOSE_CHARS.put('ł', "l");
        MANUALLY_DECOMPOSE_CHARS.put('Æ', "AE");
        MANUALLY_DECOMPOSE_CHARS.put('æ', "ae");
        MANUALLY_DECOMPOSE_CHARS.put('Œ', "OE");
        MANUALLY_DECOMPOSE_CHARS.put('œ', "oe");
        MANUALLY_DECOMPOSE_CHARS.put('ß', "ss");
        MANUALLY_DECOMPOSE_CHARS.put('ﬁ', "fi");
        MANUALLY_DECOMPOSE_CHARS.put('ﬂ', "fl");
        MANUALLY_DECOMPOSE_CHARS.put('ﬀ', "ff");
        MANUALLY_DECOMPOSE_CHARS.put('ﬃ', "ffi");
        MANUALLY_DECOMPOSE_CHARS.put('ﬄ', "ffl");
    }

    /**
     * Removes diacritics (~= accents) from a string. The case will not be altered.
     *
     * For instance, '&agrave;' will be replaced by 'a'. Note that ligatures will be left as is.
     *
     * <pre>
     * StringUtil.stripAccents("")                  = ""
     * StringUtil.stripAccents("control")           = "control"
     * StringUtil.stripAccents("&eacute;clair")     = "eclair"
     * </pre>
     *
     * NOTE: this method was copied from Apache StringUtils. Changes:
     * precompiling the regular expression for efficiency; optionally removing em space
     *
     * @param input String to be stripped
     * @return input text with diacritics removed
     *
     * @since 3.0
     */
    // See also Lucene's ASCIIFoldingFilter (Lucene 2.9) that replaces accented characters by their unaccented equivalent (and uncommitted bug fix: https://issues.apache.org/jira/browse/LUCENE-1343?focusedCommentId=12858907&page=com.atlassian.jira.plugin.system.issuetabpanels%3Acomment-tabpanel#action_12858907).
    public static String stripAccents(final String input) {
        if (input == null)
            throw new IllegalArgumentException();
        final StringBuilder decomposed = new StringBuilder(Normalizer2.getNFDInstance().normalize(input));

        // Note that this doesn't correctly remove ligatures...
        for (int i = 0; i < decomposed.length(); i++) { // Loop is much faster than regex.
            char c = decomposed.charAt(i);
            if (c >= BEGIN_COMBINING_DIACRITICAL_MARKS && c <= END_COMBINING_DIACRITICAL_MARKS) {
                decomposed.deleteCharAt(i);
                // Adjust index. Otherwise, a string like "\u0301\u0301"
                // (i.e. 2 bare accents in a row) would skip processing the second accent.
                i--;
            } else {
                String replaceWith = MANUALLY_DECOMPOSE_CHARS.get(c);
                if (replaceWith != null) {
                    decomposed.deleteCharAt(i);
                    decomposed.insert(i, replaceWith);
                }
            }
        }

        return decomposed.toString();
    }

    // "Combining Diacritical Marks" Unicode block:
    // https://en.wikipedia.org/wiki/Combining_Diacritical_Marks
    private static final char BEGIN_COMBINING_DIACRITICAL_MARKS = '\u0300';
    private static final char END_COMBINING_DIACRITICAL_MARKS = '\u036F';

    /**
     * A lowercase letter followed by an uppercase one, both matched in groups.
     */
    static final Pattern lowercaseCharFollowedByUppercase = Pattern.compile("(\\p{Ll})(\\p{Lu})");


    /**
     * Convert a string from a camel-case "identifier" style to a human-readable
     * version, by putting spaces between words, uppercasing the first letter and
     * lowercasing the rest.
     *
     * E.g. myCamelCaseString becomes "My camel case string".
     *
     * @param camelCaseString a string in camel case, i.e. multiple capitalized
     *            words glued together.
     * @param dashesToSpaces if true, also converts dashes and underscores to spaces
     * @return a human-readable version of the input string
     */
    public static String camelCaseToDisplayable(String camelCaseString, boolean dashesToSpaces) {
        String spaceified = camelCaseString;
        spaceified = lowercaseCharFollowedByUppercase.matcher(spaceified).replaceAll("$1 $2");
        if (dashesToSpaces)
            spaceified = spaceified.replaceAll("[\\-_]", " ");
        return StringUtils.capitalize(spaceified.toLowerCase());
    }

    /**
     * For a number n, return a string like "nth".
     *
     * So 1 returns "1st", 2 returns "2nd", and so on.
     *
     * @param docNumber number
     * @return ordinal for that number
     */
    public static String ordinal(int docNumber) {
        final String[] ordSuffix = { "th", "st", "nd", "rd" };
        int i = docNumber;
        if (i < 1 || i > 3)
            i = 0;
        return docNumber + ordSuffix[i];
    }

    /**
     * Convert wildcard string to regex string.
     *
     * Adapted from: http://stackoverflow.com/a/28758377
     *
     * @param wildcard wildcard pattern
     * @return equivalent regex pattern
     */
    public static String wildcardToRegex(String wildcard) {
        StringBuilder s = new StringBuilder(wildcard.length());
        s.append('^');
        for (int i = 0, is = wildcard.length(); i < is; i++) {
            char c = wildcard.charAt(i);
            switch (c) {
            case '*':
                s.append(".*");
                break;
            case '?':
                s.append(".");
                break;
            // escape special regexp-characters
            case '^':
            case '(':
            case ')':
            case '[':
            case ']':
            case '$':
            case '.':
            case '{':
            case '}':
            case '|':
            case '\\':
                s.append("\\");
                s.append(c);
                break;
            default:
                s.append(c);
                break;
            }
        }
        s.append('$');
        return s.toString();
    }

    /**
     * Lowercase string and remove any diacritics.
     *
     * Returns null if input is null.
     *
     * @param str string to desensitize
     * @return desensitized string
     */
    public static String desensitize(String str) {
        return stripAccents(str).toLowerCase();
    }

    public static String ord(int pass) {
        pass++;
        return switch (pass) {
            case 1 -> "1st";
            case 2 -> "2nd";
            case 3 -> "3rd";
            default -> pass + "th";
        };
    }

    private static final Pattern PATT_REMOVE_UNPRINTABLES = Pattern.compile(
            "[" + CHAR_ZERO_WIDTH_SPACE + CHAR_SOFT_HYPHEN + "]");

    /**
     * Remove unprintable characters and normalize to canonical unicode composition.
     * @param value string to sanitize
     * @return sanitized string
     */
    public static String sanitizeAndNormalizeUnicode(String value) {
        value = PATT_REMOVE_UNPRINTABLES.matcher(value).replaceAll("");
        return Normalizer2.getNFCInstance().normalize(value);
    }

    public static Pattern insensitiveCollatorPattern = Pattern.compile("[" /*+"\t\n\r" + CHAR_EM_SPACE*/ + CHAR_DELETE + "-\u009F" + "]");

    public static String removeCharsIgnoredByInsensitiveCollator(String s) {
        return insensitiveCollatorPattern.matcher(s).replaceAll("");
    }

    /** A backslash followed by any other character (which will be captured). */
    private static final Pattern ANY_BACKSLASH_ESCAPED_CHAR = Pattern.compile("\\\\(.)");

    /** Unescape backslash-escaped single quote.
     *
     * In BCQL, quotes need to be escaped because they also indicate where the string ends.
     * Lucene regex queries expect unescaped single quote but escaped double quote. Other
     * escapes need to be untouched (e.g. unicode escapes, escaped backslash, etc.).
     */
    public static String unescapeSingleQuoteForLuceneRegex(String input, String quoteToUnescape) {
        if (!quoteToUnescape.equals("'") && !quoteToUnescape.equals("\""))
            throw new IllegalArgumentException("only meant for quotes");
        if (quoteToUnescape.equals("\""))
            return input; // Lucene regex engine expects double quote to be escaped, so don't unescape it here
        StringBuilder result = new StringBuilder();
        Matcher matcher = ANY_BACKSLASH_ESCAPED_CHAR.matcher(input);
        while (matcher.find()) { // NOTE: will NOT find overlapping matches, which is exactly what we want!
            String escapedChar = matcher.group(1);
            // See if we want to keep this character escaped or unescape it
            String optionalBackslash = escapedChar.equals("'") ? "" : "\\";
            matcher.appendReplacement(result, Matcher.quoteReplacement(optionalBackslash + escapedChar));
        }
        matcher.appendTail(result); // add the final bit
        return result.toString();
    }

    /** A character optionally preceded by a backslash */
    private static final Pattern REGULAR_OR_ESCAPED_CHAR = Pattern.compile("(\\\\?)(.)");

    /** Backslash-escape single or double quote.
     *
     * In BCQL, unlike in Lucene regexes, quotes need to be escaped because they also indicate where the string ends.
     * See {@link #unescapeSingleQuoteForLuceneRegex(String, String)}.
     */
    public static String escapeQuoteForBcql(String input, String quoteToEscape) {
        assert quoteToEscape.equals("'") || quoteToEscape.equals("\"") : "only meant for quotes";
        StringBuilder result = new StringBuilder();
        Matcher matcher = REGULAR_OR_ESCAPED_CHAR.matcher(input);
        while (matcher.find()) { // NOTE: will NOT find overlapping matches, which is exactly what we want!
            String optEscape = matcher.group(1); // either a backslash or empty string; we can just double it below
            String charFound = matcher.group(2);
            // See if we want to escape this character.
            // If yes, and the character was already escaped, also escape that backslash.
            // (so ' becomes \' but \' becomes \\')
            // This ensures that unescaping later will work correctly.
            String optionalBackslash = charFound.equals(quoteToEscape) ? "\\" : "";
            matcher.appendReplacement(result, Matcher.quoteReplacement(optEscape + optionalBackslash + charFound));
        }
        matcher.appendTail(result); // add the final bit
        return result.toString();
    }

    /** Remove characters that shouldn't occur in a capture name.
     *  Used for e.g. capturing tags using a regular expression. */
    public static String sanitizeCaptureName(String stringOrRegex) {
        String name = stringOrRegex.replaceAll("[^\\p{L}\\p{N}\\-._]+", "");
        if (name.isEmpty())
            return "span";
        return name;
    }
}
