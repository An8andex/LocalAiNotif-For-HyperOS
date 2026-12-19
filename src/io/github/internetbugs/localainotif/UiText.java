package io.github.internetbugs.localainotif;

import java.util.Locale;

/** A catalog entry. Resolve at display time, even for long-lived presets and download results. */
final class UiText {
    private final String[] translations;
    private final Object[] arguments;

    UiText(String... translations) {
        this(translations, null);
    }

    private UiText(String[] translations, Object[] arguments) {
        this.translations = translations;
        this.arguments = arguments;
    }

    UiText withArgs(Object... args) {
        return new UiText(translations, args);
    }

    String get() {
        String pattern = translations[ModuleLanguage.current().index];
        return arguments == null ? pattern : String.format(Locale.ROOT, pattern, arguments);
    }

    String format(Object... args) {
        return String.format(Locale.ROOT, get(), args);
    }

    boolean matches(CharSequence text) {
        if (text == null) return false;
        for (String translation : translations) {
            if (translation.contentEquals(text)) return true;
        }
        return false;
    }

    String describe(String body) {
        return get() + Messages.SEPARATOR.get() + body;
    }

    static String outputLanguage(boolean usePhoneLanguage) {
        return (usePhoneLanguage ? Messages.PHONE_LANGUAGE : Messages.ORIGINAL_LANGUAGE).get();
    }

    static String characters(int count) {
        return Messages.CHARACTERS.format(count);
    }

    static String seconds(int count) {
        return Messages.SECONDS.format(count);
    }

    static String withDefault(String label, boolean isDefault) {
        return isDefault ? Messages.DEFAULT_LABEL.format(label) : label;
    }

    static String inParentheses(String detail) {
        return Messages.IN_PARENTHESES.format(detail);
    }
}
