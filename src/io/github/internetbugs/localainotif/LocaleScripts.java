package io.github.internetbugs.localainotif;

import java.util.Locale;

/** Keep UI labels and phone-language recaps consistent when a locale omits its script. */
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
