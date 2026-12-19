package io.github.internetbugs.localainotif;

import java.util.Locale;

/** Resolve the script for module UI labels when a locale omits it. */
final class LocaleScripts {
    private LocaleScripts() {}

    static String of(Locale locale) {
        String script = locale.getScript();
        if (!script.isEmpty() || !"zh".equals(locale.getLanguage())) return script;
        return switch (locale.getCountry()) {
            case "TW", "HK", "MO" -> "Hant";
            default -> "Hans";
        };
    }
}
