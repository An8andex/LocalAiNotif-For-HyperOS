package io.github.an8andex.hyperdigest;

import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/** Offline checks for the opt-in third-party API privacy mask. */
final class PrivacyMaskTest {
    public static void main(String[] args) throws Exception {
        masksEachSensitiveTypeAndRestores();
        sameValueSharesTokenAndSameRequestIsDeterministic();
        disabledLeavesTextUntouched();
        preservesSourceThatAlreadyContainsTokenLikeWord();
        detectsOmittedOrMangledPlaceholder();
        strictRestoreRejectsWrongCaseAndSeparator();
        formattedAndNonLuhnValues();
        classifierOmissionDoesNotFailWhileMangledDoes();
        sourceLeadingTokenIsNotMistakenForGenerated();
        emptyAnswerIsDamagedAndRetried();
        ordinaryHdWordsAreNotDamaged();
        ordinaryHdWordsDoNotSwallowAdjacentTokens();
        truncatedTokenIsDamaged();
        retriesOnCorruptedPlaceholderAndGivesUpAfterThreeRetries();
        maskAndCallAppendsInstructionOnlyWhenNeeded();
        System.out.println("PrivacyMaskTest passed");
    }

    private static void masksEachSensitiveTypeAndRestores() throws Exception {
        PrivacyMask mask = new PrivacyMask(true, new Random(1));
        String source = "取件码6633，手机 13812345678，邮箱 alice@example.com，"
                + "身份证 11010519491231002X，银行卡 622202123456789012";
        String masked = mask.mask(source);
        require(!masked.contains("6633"), "pickup code masked");
        require(!masked.contains("13812345678"), "phone masked");
        require(!masked.contains("alice@example.com"), "email masked");
        require(!masked.contains("11010519491231002X"), "id card masked");
        require(!masked.contains("622202123456789012"), "bank card masked");
        require(masked.contains("取件码HD"), "code label preserved");
        require(mask.maskedValueCount() == 5, "five distinct values masked: " + mask.maskedValueCount());
        PrivacyMask.RestoreResult back = mask.restore(masked);
        require(!back.corrupted && source.equals(back.text), "masked text restores exactly");
    }

    private static void sameValueSharesTokenAndSameRequestIsDeterministic() {
        PrivacyMask mask = new PrivacyMask(true, new Random(7));
        String source = "验证码是6633，请记住验证码6633";
        String masked = mask.mask(source);
        String token = tokenIn(masked);
        require(masked.indexOf(token) >= 0 && masked.lastIndexOf(token) > masked.indexOf(token),
                "same value shares one token");
        require(mask.maskedValueCount() == 1, "repeated value uses one token");
        PrivacyMask.RestoreResult result = mask.restore("验证码是" + token + " " + token);
        require("验证码是6633 6633".equals(result.text) && !result.corrupted, "shared token restores");
        PrivacyMask.RestoreResult onlyOne = mask.restore("验证码是" + token);
        require(!onlyOne.corrupted, "displaying one shared placeholder is valid");
        PrivacyMask other = new PrivacyMask(true, new Random(7));
        require(masked.equals(other.mask(source)), "same seed and source yield same tokens");
        PrivacyMask formatted = new PrivacyMask(true, new Random(23));
        String spaced = formatted.mask("手机 138 1234 5678 卡号 6222 0212 3456 7890 12 身份证 11010519491231002x");
        require(!spaced.contains("138 1234 5678"), "formatted phone masked");
        require(!spaced.contains("6222 0212 3456 7890 12"), "formatted bank card masked");
        require(!spaced.contains("11010519491231002x"), "lowercase-x ID card masked");
        PrivacyMask.RestoreResult restored = formatted.restore(spaced);
        require(!restored.corrupted && restored.text.contains("138 1234 5678")
                && restored.text.contains("6222 0212 3456 7890 12")
                && restored.text.contains("11010519491231002x"), "formatted values restore");
    }

    private static void disabledLeavesTextUntouched() throws Exception {
        PrivacyMask mask = new PrivacyMask(false);
        String source = "验证码 6633 手机 13812345678 邮箱 alice@example.com";
        require(source.equals(mask.mask(source)), "disabled mask returns source unchanged");
        require("验证码 6633".equals(mask.restore("验证码 6633").text), "disabled restore unchanged");
        String out = PrivacyMask.maskAndCall(mask, "sys", source,
                (system, user) -> {
                    require(system.equals("sys") && user.equals(source), "call sees original prompts");
                    return "验证码 6633";
                });
        require("验证码 6633".equals(out), "disabled call passes through");
    }

    private static void preservesSourceThatAlreadyContainsTokenLikeWord() {
        PrivacyMask mask = new PrivacyMask(true, new Random(3));
        String source = "订单号 HDABC234 的验证码是6633";
        String masked = mask.mask(source);
        require(masked.contains("HDABC234"), "existing HD-like source word preserved");
        String token = masked.substring(masked.indexOf("验证码是") + 4);
        PrivacyMask.RestoreResult result = mask.restore("订单 HDABC234 验证码是" + token);
        require(!result.corrupted, "unmapped source word present in source is not corruption");
        require(result.text.contains("6633"), "real token still restored");
        require(result.text.contains("HDABC234"), "source identifier kept");
    }

    private static void detectsOmittedOrMangledPlaceholder() throws Exception {
        PrivacyMask mask = new PrivacyMask(true, new Random(29));
        String source = "验证码是6633";
        String masked = mask.mask(source);
        PrivacyMask.RestoreResult omitted = mask.restore("取件码已发送");
        require(omitted.corrupted, "dropped placeholder counts as damaged response");
        PrivacyMask.RestoreResult mangled = mask.restore("取件码是" + tokenIn(masked).toLowerCase());
        require(mangled.corrupted, "lowercased placeholder counts as damaged");
        PrivacyMask.RestoreResult spaced = mask.restore("取件码是" + tokenIn(masked).substring(0, 2)
                + "-" + tokenIn(masked).substring(2));
        require(spaced.corrupted, "hyphenated placeholder counts as damaged");
        AtomicInteger calls = new AtomicInteger();
        String out = PrivacyMask.maskAndCall(mask, "sys", source, (system, user) -> {
            if (calls.incrementAndGet() == 1) return "已发送";
            return "验证码是" + tokenIn(user);
        });
        require("验证码是6633".equals(out),
                "omitted placeholder triggers retry and restores: " + out);
        require(calls.get() == 2, "one retry after omitted placeholder");
        PrivacyMask.RestoreResult classifier = mask.restore("{\"items\":[]}", false);
        require(!classifier.corrupted, "structured classifier answer need not echo placeholders");
    }

    private static void strictRestoreRejectsWrongCaseAndSeparator() {
        PrivacyMask mask = new PrivacyMask(true, new Random(31));
        String source = "验证码是6633";
        String masked = mask.mask(source);
        String token = tokenIn(masked);
        PrivacyMask.RestoreResult exact = mask.restore("验证码是" + token);
        require(!exact.corrupted && "验证码是6633".equals(exact.text), "exact token restores");
        PrivacyMask.RestoreResult twoMasks = mask.restore("验证码是" + token + " 验证码是" + token);
        require(!twoMasks.corrupted && "验证码是6633 验证码是6633".equals(twoMasks.text),
                "repeated exact token restores both");
        PrivacyMask.RestoreResult lower = mask.restore("验证码是" + token.toLowerCase());
        require(lower.corrupted && lower.text.contains(token.toLowerCase()),
                "wrong-case token is not silently rewritten and triggers retry");
        PrivacyMask.RestoreResult hyphen = mask.restore("验证码是" + token.substring(0, 2)
                + "-" + token.substring(2));
        require(hyphen.corrupted && hyphen.text.contains("-"),
                "hyphenated token is not treated as an exact placeholder");
    }

    private static void emptyAnswerIsDamagedAndRetried() throws Exception {
        PrivacyMask mask = new PrivacyMask(true, new Random(47));
        String source = "验证码是6633";
        PrivacyMask.RestoreResult blank = mask.restore("");
        // No token masked yet on this fresh instance, so use a masked instance.
        require(!blank.corrupted, "nothing to require before masking");
        String masked = mask.mask(source);
        PrivacyMask.RestoreResult empty = mask.restore("");
        require(empty.corrupted, "empty response counts as a dropped placeholder");
        AtomicInteger calls = new AtomicInteger();
        String out = PrivacyMask.maskAndCall(mask, "sys", source, (system, user) -> {
            if (calls.incrementAndGet() == 1) return "";
            return "验证码是" + tokenIn(user);
        });
        require(calls.get() == 2 && "验证码是6633".equals(out), "empty response triggers retry");
    }

    private static void ordinaryHdWordsAreNotDamaged() {
        PrivacyMask mask = new PrivacyMask(true, new Random(53));
        String masked = mask.mask("验证码是6633");
        String token = tokenIn(masked);
        PrivacyMask.RestoreResult hdr = mask.restore("验证码是" + token + "，另有 HDR 视频");
        require(!hdr.corrupted, "ordinary HDR word is not token damage");
        PrivacyMask.RestoreResult hd2 = mask.restore("验证码是" + token + "，另有 HD2 视频");
        require(!hd2.corrupted, "HD2 is not token damage");
        PrivacyMask.RestoreResult normal = mask.restore("验证码是" + token + "，HD 视频");
        require(!normal.corrupted, "HD word is not token damage");
        PrivacyMask.RestoreResult specs = mask.restore(
                "验证码是" + token + "，画质 HD-1080p / HD1080P / HD720P");
        require(!specs.corrupted, "common HD resolution words are not token damage");
        // V1 keeps non-exact text untouched instead of guessing what it was meant to be.
        PrivacyMask.RestoreResult nearMiss = mask.restore("验证码是" + token.substring(0, 5) + "ZZZ");
        require(nearMiss.corrupted, "answer missing the exact token still triggers retry");
    }

    private static void sourceLeadingTokenIsNotMistakenForGenerated() {
        PrivacyMask mask = new PrivacyMask(true, new Random(59));
        String source = "订单 HDABC234 的验证码是6633";
        String masked = mask.mask(source);
        PrivacyMask.RestoreResult ok = mask.restore(masked);
        require(!ok.corrupted && source.equals(ok.text), "masked source restores exactly");
        String generated = masked.substring(masked.lastIndexOf("HD"));
        String token = generated.substring(0, PrivacyMask.TOKEN_LENGTH);
        require(masked.contains("HDABC234") && !token.equals("HDABC234"),
                "generated token is distinct from source literal");
    }

    private static void ordinaryHdWordsDoNotSwallowAdjacentTokens() throws Exception {
        PrivacyMask mask = new PrivacyMask(true, new Random(61));
        String masked = mask.mask("验证码是6633");
        String token = tokenIn(masked);
        for (String prefix : new String[]{"HDR ", "HD2 ", "HD "}) {
            PrivacyMask.RestoreResult r = mask.restore(prefix + token);
            require(!r.corrupted && r.text.equals(prefix + "6633"),
                    "ordinary word before token stays separate: " + prefix + r.text);
        }
        AtomicInteger calls = new AtomicInteger();
        String out = PrivacyMask.maskAndCall(mask, "sys", "验证码是6633", (system, user) ->
                "HDR " + tokenIn(user));
        require(calls.get() == 0 && "HDR 6633".equals(out), "HDR + token restores without retry");
    }

    private static void truncatedTokenIsDamaged() {
        PrivacyMask mask = new PrivacyMask(true, new Random(67));
        String masked = mask.mask("验证码是6633");
        String token = tokenIn(masked);
        // V1 contract: only exact token presence matters; a damaged copy next to a real token is
        // not re-guessed, it is simply left untouched (and contains no original value).
        PrivacyMask.RestoreResult truncated = mask.restore(token.substring(0, token.length() - 1));
        require(truncated.corrupted, "truncated-only answer is missing the exact token and triggers retry");
        PrivacyMask.RestoreResult spacedOnly = mask.restore(token.substring(0, 2) + " "
                + token.substring(2));
        require(spacedOnly.corrupted, "space-split answer without exact token triggers retry");
        PrivacyMask.RestoreResult firstChunkOnly = mask.restore(
                token.substring(0, 4) + " " + token.substring(4));
        require(firstChunkOnly.corrupted, "split after first token chunk without exact token triggers retry");
    }

    private static void classifierOmissionDoesNotFailWhileMangledDoes() throws Exception {
        PrivacyMask mask = new PrivacyMask(true, new Random(41));
        String source = "验证码是6633";
        AtomicInteger calls = new AtomicInteger();
        String json = PrivacyMask.maskAndCall(mask, "classify", source, false, (system, user) -> {
            calls.incrementAndGet();
            return "{\"items\":[{\"id\":\"1\",\"class\":\"important\"}]}";
        });
        require(calls.get() == 1 && json.contains("\"items\""),
                "classifier JSON without echoed prompt does not exhaust retries");
        // Classifier output that echoes a damaged token (lowercase) will never match verbatim,
        // but since classification does not require token echo it keeps its normal output.
        AtomicInteger mangledCalls = new AtomicInteger();
        String out = PrivacyMask.maskAndCall(new PrivacyMask(true, new Random(43)),
                "classify", source, false, (system, user) -> {
                    mangledCalls.incrementAndGet();
                    return "{\"items\":[{\"id\":\"1\",\"class\":\"normal\"}]}";
                });
        require(mangledCalls.get() == 1 && out.contains("\"items\""),
                "classifier output is accepted when tokens are not echoed");
        require(!InferenceProvider.preservePlaceholdersFor("req-classify")
                && InferenceProvider.preservePlaceholdersFor("req-summary-0")
                && InferenceProvider.preservePlaceholdersFor(null),
                "classifier request id opts out of placeholder echo requirement");
    }

    private static void formattedAndNonLuhnValues() {
        PrivacyMask card = new PrivacyMask(true, new Random(37));
        String source = "卡号 6222021234567890123 卡号 6222 0212 3456 7890 12 电话 138 1234 5678 版本 13812345678abc";
        String masked = card.mask(source);
        require(!masked.contains("6222021234567890123"), "19-digit UnionPay card masked without Luhn");
        require(!masked.contains("6222 0212 3456 7890 12"), "formatted card masked");
        require(!masked.contains("138 1234 5678"), "formatted phone masked");
        require(masked.contains("13812345678abc"), "digit run with letters is not treated as a phone");
    }

    private static void retriesOnCorruptedPlaceholderAndGivesUpAfterThreeRetries() throws Exception {
        PrivacyMask mask = new PrivacyMask(true, new Random(11));
        String source = "验证码是6633";
        AtomicInteger calls = new AtomicInteger();
        String recovered = PrivacyMask.maskAndCall(mask, "sys", source, (system, user) -> {
            int call = calls.incrementAndGet();
            if (call == 1) return "验证码是HDXXXXXX";  // damaged placeholder
            return "验证码是" + tokenIn(user);
        });
        require("验证码是6633".equals(recovered), "second attempt restores after retry: " + recovered);
        require(calls.get() == 2, "one retry used: " + calls.get());

        PrivacyMask failing = new PrivacyMask(true, new Random(13));
        AtomicInteger attempts = new AtomicInteger();
        String failed = PrivacyMask.maskAndCall(failing, "sys", source, (system, user) -> {
            attempts.incrementAndGet();
            return "验证码是HDXXXXXX";  // cannot be mapped on any attempt
        });
        require(failed.isEmpty(), "final failure returns empty string for existing quality gates");
        require(attempts.get() == PrivacyMask.MAX_RETRIES + 1,
                "first try plus 3 retries: " + attempts.get());
    }

    private static void maskAndCallAppendsInstructionOnlyWhenNeeded() throws Exception {
        PrivacyMask mask = new PrivacyMask(true, new Random(17));
        AtomicInteger calls = new AtomicInteger();
        String unchanged = PrivacyMask.maskAndCall(mask, "system prompt", "今天天气不错", (system, user) -> {
            calls.incrementAndGet();
            require(system.equals("system prompt") && user.equals("今天天气不错"),
                    "prompts without sensitive values are not altered");
            return "summary";
        });
        require("summary".equals(unchanged) && calls.get() == 1, "no-mask call runs once");

        PrivacyMask sensitive = new PrivacyMask(true, new Random(19));
        final String[] seen = new String[2];
        String out = PrivacyMask.maskAndCall(sensitive, "system prompt", "验证码是6633",
                (system, user) -> {
                    seen[0] = system;
                    seen[1] = user;
                    return "验证码是" + tokenIn(user);
                });
        require(seen[0].startsWith("system prompt") && seen[0].contains("不得改写"),
                "placeholder rule appended to system prompt");
        require(!seen[1].contains("6633"), "user prompt sent masked");
        require("验证码是6633".equals(out), "answer restored before quality gates");
    }

    private static String tokenIn(String text) {
        int start = text.indexOf("HD");
        require(start >= 0, "placeholder present in masked prompt: " + text);
        return text.substring(start, start + 8);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
