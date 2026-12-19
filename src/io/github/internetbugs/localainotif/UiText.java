package io.github.internetbugs.localainotif;

import java.util.Locale;

/** Bilingual strings for Java-built views and messages. Keep both versions in long-lived objects. */
record UiText(String zh, String en) {
    static final UiText SETTINGS_ENTRY = new UiText("端侧AI通知总结", "LocalAiNotif");
    static final UiText SUMMARY = new UiText("AI 摘要", "AI summary");
    static final UiText RECAP = new UiText("AI 概括", "AI recap");
    static final UiText PRIORITY = new UiText("重要通知", "Priority notifications");
    static final UiText PROMOTIONS = new UiText("推广通知", "Promotions");
    static final UiText REDUCE = new UiText("减少干扰", "Reduce interruptions");
    static final UiText MODELS = new UiText("本地模型", "Local models");
    static final UiText MODEL = new UiText("端侧模型", "On-device model");
    static final UiText ABOUT = new UiText("关于", "About");
    static final UiText CANCEL = new UiText("取消", "Cancel");
    static final UiText CLOSE = new UiText("关闭", "Close");
    static final UiText NOT_DOWNLOADED = new UiText("未下载", "Not downloaded");
    static final UiText VERIFYING = new UiText("校验中", "Verifying");

    String get() {
        return tr(zh, en);
    }

    String describe(String body) {
        return get() + tr("：", ": ") + body;
    }

    // Only the injected Settings and SystemUI copies use this override. Never change a host locale.
    private static volatile ModuleLanguage hostLanguage = ModuleLanguage.SYSTEM;

    static boolean setHostLanguage(ModuleLanguage language) {
        if (hostLanguage == language) return false;
        hostLanguage = language;
        return true;
    }

    static boolean isChinese() {
        return switch (hostLanguage) {
            case CHINESE -> true;
            case ENGLISH -> false;
            case SYSTEM -> "zh".equals(Locale.getDefault().getLanguage());
        };
    }

    static String tr(String zh, String en) {
        return isChinese() ? zh : en;
    }

    static String fmt(String zh, String en, Object... args) {
        return String.format(Locale.ROOT, tr(zh, en), args);
    }

    static String recapLanguage(boolean usePhoneLanguage) {
        return usePhoneLanguage ? tr("跟随手机语言", "Phone language") : tr("跟随消息原文语言", "Original language");
    }

    static String characters(int count) {
        return count + tr(" 字", " characters");
    }

    static String seconds(int count) {
        return count + tr(" 秒", " s");
    }

    static String withDefault(String label, boolean isDefault) {
        return isDefault ? label + tr("（默认）", " (default)") : label;
    }

    static String inParentheses(String detail) {
        return fmt("（%s）", " (%s)", detail);
    }
}
