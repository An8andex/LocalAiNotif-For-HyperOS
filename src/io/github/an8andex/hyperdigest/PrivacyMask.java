package io.github.an8andex.hyperdigest;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Opt-in privacy guard for the third-party API backend.
 *
 * <p>Sensitive values (verification/pickup codes, phone numbers, e-mail addresses, Chinese
 * ID numbers and bank card numbers) are replaced by random per-request placeholders before
 * a prompt leaves the device. The mapping lives only in memory for the duration of one
 * request; the model answer is restored before any quality guardrail or UI sees it.
 */
final class PrivacyMask {
    /** Extra attempts after the first one when the model damages a placeholder. */
    static final int MAX_RETRIES = 3;
    private static final String TOKEN_PREFIX = "HD";
    private static final String TOKEN_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int TOKEN_SUFFIX_LENGTH = 6;
    static final int TOKEN_LENGTH = TOKEN_PREFIX.length() + TOKEN_SUFFIX_LENGTH;
    private static final SecureRandom SHARED_RANDOM = new SecureRandom();
    private static final String PLACEHOLDER_RULE =
            "\n原文中形如 HD 加 6 位大写字母数字的 8 位大写占位符代表敏感信息，必须逐字原样保留，"
            + "不得改写、翻译、拆分、加空格、加连字符、改大小写或省略。 Placeholders are"
            + " 8-character uppercase alphanumeric strings starting with HD; keep them verbatim"
            + " without rewriting, translating, splitting, spacing out, hyphenating, changing"
            + " case, or omitting them.";

    private static final Pattern EMAIL = Pattern.compile(
            "(?i)(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?![A-Za-z0-9-])");
    private static final Pattern ID_CARD = Pattern.compile(
            "(?<!\\d)[1-9]\\d{5}(?:19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}[\\dXx](?!\\d)");
    private static final Pattern BANK_CARD = Pattern.compile(
            "(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)");
    private static final Pattern PHONE = Pattern.compile(
            "(?<![A-Za-z0-9])(?:\\+?86[ -]?)?1[3-9]\\d(?:[ -]?\\d{4}){2}(?![A-Za-z0-9])");
    /** Placeholder shape plus tolerance for spaces/hyphens or case changes. */
    /** Token-like text; a different shape, separator or letter case is damage and triggers a retry. */
    private static final Pattern TOKEN_SHAPE = Pattern.compile(
            "(?i)(?<![A-Za-z0-9])HD(?:[ \t-]?[A-Z0-9]){1,12}(?![A-Za-z0-9])");

    private final boolean enabled;
    private final Random random;
    private final Map<String, String> valueToToken = new HashMap<>();
    private final Map<String, String> tokenToValue = new HashMap<>();
    private final StringBuilder original = new StringBuilder();

    PrivacyMask(boolean enabled) {
        this(enabled, SHARED_RANDOM);
    }

    PrivacyMask(boolean enabled, Random random) {
        this.enabled = enabled;
        this.random = random;
    }

    boolean isEnabled() {
        return enabled;
    }

    int maskedValueCount() {
        return valueToToken.size();
    }

    /** Masks one prompt; repeated values across system/user prompts share one token. */
    String mask(String text) {
        if (!enabled || text == null || text.isEmpty()) return text == null ? "" : text;
        original.append('\n').append(text);
        List<Span> spans = new ArrayList<>();
        collect(EMAIL, text, 0, 4, spans, null);
        collect(ID_CARD, text, 0, 3, spans, PrivacyMask::validIdCard);
        collect(BANK_CARD, text, 0, 2, spans, PrivacyMask::validBankCard);
        collect(PHONE, text, 0, 1, spans, null);
        collect(InferenceProvider.EXPLICIT_CODE_PATTERN, text, 2, 5, spans, null);
        if (spans.isEmpty()) return text;
        spans.sort(Comparator.comparingInt((Span s) -> s.start)
                .thenComparingInt((Span s) -> -(s.end - s.start))
                .thenComparingInt((Span s) -> -s.priority));
        StringBuilder out = new StringBuilder(text.length() + 32);
        int cursor = 0;
        for (Span span : spans) {
            if (span.start < cursor) continue;
            out.append(text, cursor, span.start);
            out.append(tokenFor(span.value, text));
            cursor = span.end;
        }
        out.append(text, cursor, text.length());
        return out.toString();
    }

    private void collect(Pattern pattern, String text, int group, int priority,
            List<Span> spans, Predicate<String> validator) {
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            String value = matcher.group(group);
            if (value == null || value.isEmpty()) continue;
            if (validator != null && !validator.test(value)) continue;
            spans.add(new Span(matcher.start(group), matcher.end(group), value, priority));
        }
    }

    private String tokenFor(String value, String source) {
        String existing = valueToToken.get(value);
        if (existing != null) return existing;
        String token;
        do {
            token = newToken();
        } while (tokenToValue.containsKey(token) || containsIgnoreCase(source, token)
                || containsIgnoreCase(original.toString(), token));
        valueToToken.put(value, token);
        tokenToValue.put(token, value);
        return token;
    }

    private String newToken() {
        StringBuilder sb = new StringBuilder(TOKEN_PREFIX.length() + TOKEN_SUFFIX_LENGTH);
        sb.append(TOKEN_PREFIX);
        for (int i = 0; i < TOKEN_SUFFIX_LENGTH; i++) {
            sb.append(TOKEN_ALPHABET.charAt(random.nextInt(TOKEN_ALPHABET.length())));
        }
        return sb.toString();
    }

    private static boolean containsIgnoreCase(String text, String needle) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
    }

    /**
     * Restores placeholders in a model answer. {@code corrupted} is set when a placeholder-shaped
     * sequence that cannot be mapped survives, so the caller can retry instead of showing garbage.
     */
    RestoreResult restore(String answer) {
        return restore(answer, true);
    }

    /**
     * @param requireAllTokens when true, a masked placeholder missing from the answer is treated
     *        as damage; structured responses that never echo input text (classification) pass false.
     */
    RestoreResult restore(String answer, boolean requireAllTokens) {
        if (!enabled || tokenToValue.isEmpty()) {
            return new RestoreResult(answer == null ? "" : answer, false);
        }
        if (answer == null || answer.isEmpty()) {
            // A blank answer is the worst case of a dropped placeholder.
            return new RestoreResult("", requireAllTokens);
        }
        String source = original.toString();
        List<String> tokens = new ArrayList<>(tokenToValue.keySet());
        boolean[] seen = new boolean[tokens.size()];
        StringBuilder out = new StringBuilder(answer.length() + 32);
        int cursor = 0;
        boolean corrupted = false;
        Matcher shape = TOKEN_SHAPE.matcher(answer);
        while (shape.find()) {
            int start = shape.start();
            int end = shape.end();
            if (start < cursor) continue;
            int tokenStart = start;
            int tokenEnd = end;
            while (tokenStart < tokenEnd && answer.charAt(tokenStart) == ' ') tokenStart++;
            while (tokenEnd > tokenStart && answer.charAt(tokenEnd - 1) == ' ') tokenEnd--;
            String candidate = answer.substring(tokenStart, tokenEnd);
            String exactValue = candidate.length() == TOKEN_LENGTH
                    && candidate.startsWith(TOKEN_PREFIX)
                    ? tokenToValue.get(candidate) : null;
            if (exactValue != null) {
                seen[indexOf(tokens, candidate)] = true;
                out.append(answer, cursor, tokenStart).append(exactValue);
                cursor = tokenEnd;
                continue;
            }
            if (source.contains(candidate)) {
                // The source itself contained this exact literal; keep it untouched.
                out.append(answer, cursor, tokenEnd);
                cursor = tokenEnd;
                continue;
            }
            if (looksLikeDamagedToken(candidate, tokens)) corrupted = true;
            out.append(answer, cursor, tokenEnd);
            cursor = tokenEnd;
        }
        out.append(answer, cursor, answer.length());
        if (requireAllTokens) {
            for (int i = 0; i < tokens.size(); i++) {
                if (!seen[i] && !source.contains(tokens.get(i))) {
                    // A placeholder present in the prompt disappeared from the model answer.
                    corrupted = true;
                }
            }
        }
        return new RestoreResult(out.toString(), corrupted);
    }

    private static boolean looksLikeDamagedToken(String candidate, List<String> tokens) {
        String normalized = normalize(candidate);
        // Exact 8-char token shape (case/separator variant after normalization), or a
        // separator/hyphen/spacing variant that still has the token character count.
        if (normalized.length() == TOKEN_LENGTH && normalized.startsWith(TOKEN_PREFIX)
                && allTokenChars(normalized)) {
            return true;
        }
        // A copy of the token with one changed/repeated/dropped character (e.g. HDXXXXXX, HDZZZZZZ).
        String upper = candidate.toUpperCase(Locale.ROOT);
        for (String token : tokens) {
            if (upper.length() == TOKEN_LENGTH && upper.startsWith(TOKEN_PREFIX)
                    && sharedPrefixLength(upper, token) >= 5) {
                return true;
            }
            if (upper.length() == TOKEN_LENGTH && upper.startsWith("HD")
                    && levenshteinAtMost(upper, token, 1)) {
                return true;
            }
        }
        return false;
    }

    private static int sharedPrefixLength(String a, String b) {
        int limit = Math.min(a.length(), b.length());
        int i = 0;
        while (i < limit && a.charAt(i) == b.charAt(i)) i++;
        return i;
    }

    private static boolean levenshteinAtMost(String a, String b, int limit) {
        if (Math.abs(a.length() - b.length()) > limit) return false;
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) previous[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            int rowMin = current[0];
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1),
                        previous[j - 1] + cost);
                rowMin = Math.min(rowMin, current[j]);
            }
            if (rowMin > limit) return false;
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()] <= limit;
    }

    private static int indexOf(List<String> tokens, String token) {
        for (int i = 0; i < tokens.size(); i++) if (tokens.get(i).equals(token)) return i;
        return -1;
    }

    /**
     * Masks system/user prompts, appends the placeholder-preservation rule only when sensitive
     * values were found, restores each answer, and retries up to {@link #MAX_RETRIES} times when
     * a response damages a placeholder. Returns an empty string after the final failed attempt so
     * the existing quality gates fall back to native notification text.
     */
    static String maskAndCall(PrivacyMask mask, String systemPrompt, String userPrompt, Call call)
            throws Exception {
        return maskAndCall(mask, systemPrompt, userPrompt, true, call);
    }

    static String maskAndCall(PrivacyMask mask, String systemPrompt, String userPrompt,
            boolean requireAllTokens, Call call) throws Exception {
        if (mask == null || !mask.enabled) return call.call(systemPrompt, userPrompt);
        String maskedSystem = mask.mask(systemPrompt);
        String maskedUser = mask.mask(userPrompt);
        if (mask.maskedValueCount() == 0) return call.call(maskedSystem, maskedUser);
        maskedSystem = maskedSystem + PLACEHOLDER_RULE;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            RestoreResult restored = mask.restore(call.call(maskedSystem, maskedUser), requireAllTokens);
            if (!restored.corrupted) return restored.text;
        }
        return "";
    }

    interface Call {
        String call(String systemPrompt, String userPrompt) throws Exception;
    }

    static final class RestoreResult {
        final String text;
        final boolean corrupted;

        RestoreResult(String text, boolean corrupted) {
            this.text = text;
            this.corrupted = corrupted;
        }
    }

    private static final class Span {
        final int start;
        final int end;
        final String value;
        final int priority;

        Span(int start, int end, String value, int priority) {
            this.start = start;
            this.end = end;
            this.value = value;
            this.priority = priority;
        }
    }

    private static boolean allTokenChars(String token) {
        for (int i = TOKEN_PREFIX.length(); i < token.length(); i++) {
            if (TOKEN_ALPHABET.indexOf(token.charAt(i)) < 0) return false;
        }
        return true;
    }

    private static String normalize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '-') continue;
            sb.append(Character.toUpperCase(ch));
        }
        return sb.toString();
    }

    private static boolean validBankCard(String text) {
        StringBuilder digits = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= '0' && ch <= '9') digits.append(ch);
        }
        if (digits.length() < 13 || digits.length() > 19) return false;
        int sum = 0;
        boolean doubleDigit = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int digit = digits.charAt(i) - '0';
            if (doubleDigit) {
                digit *= 2;
                if (digit > 9) digit -= 9;
            }
            sum += digit;
            doubleDigit = !doubleDigit;
        }
        if (sum % 10 == 0) return true;
        // Notifications sometimes truncate or mistype a card; still recognize common 16-19 digit
        // UnionPay (62), Visa (4), Mastercard (5) and domestic (6) BIN ranges.
        if (digits.length() < 16 || digits.length() > 19) return false;
        char first = digits.charAt(0);
        return first == '6' || first == '4' || first == '5';
    }

    private static boolean validIdCard(String text) {
        if (text.length() != 18) return false;
        int[] weights = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
        char[] check = {'1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2'};
        int sum = 0;
        for (int i = 0; i < 17; i++) {
            char ch = text.charAt(i);
            if (ch < '0' || ch > '9') return false;
            sum += (ch - '0') * weights[i];
        }
        char last = Character.toUpperCase(text.charAt(17));
        if (last != 'X' && (last < '0' || last > '9')) return false;
        return check[sum % 11] == last;
    }
}
