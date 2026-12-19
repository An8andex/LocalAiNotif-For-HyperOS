package io.github.internetbugs.localainotif;

import android.app.LocaleManager;
import android.content.Context;
import android.os.LocaleList;

import java.util.Locale;

/** Android persists the app locale. An empty locale list restores the phone's language. */
final class ModuleLanguage {
    static final ModuleLanguage SYSTEM = new ModuleLanguage("", "", -1);
    private static volatile ModuleLanguage hostLanguage = SYSTEM;
    private static volatile Resolved cached;
    private record Resolved(Locale locale, ModuleLanguage language) {}

    final String tag;
    final int index;
    private final String nativeName;
    private final Locale locale;

    ModuleLanguage(String tag, String nativeName, int index) {
        this.tag = tag;
        this.index = index;
        this.nativeName = nativeName;
        this.locale = Locale.forLanguageTag(tag);
    }

    String label() {
        return this == SYSTEM ? Messages.LANGUAGE_SYSTEM.get() : nativeName;
    }

    // Only injected copies of the module use this override. Leave the host process locale alone.
    static boolean setHostLanguage(ModuleLanguage language) {
        if (hostLanguage == language) return false;
        hostLanguage = language;
        return true;
    }

    static ModuleLanguage current() {
        ModuleLanguage override = hostLanguage;
        if (override != SYSTEM) return override;
        Locale locale = Locale.getDefault();
        Resolved previous = cached;
        if (previous != null && locale.equals(previous.locale)) return previous.language;
        ModuleLanguage resolved = match(locale);
        if (resolved == SYSTEM) resolved = fromTag("en");
        cached = new Resolved(locale, resolved);
        return resolved;
    }

    static ModuleLanguage fromTag(String tag) {
        return tag == null || tag.isEmpty() ? SYSTEM : match(Locale.forLanguageTag(tag));
    }

    private static ModuleLanguage match(Locale locale) {
        String script = LocaleScripts.of(locale);
        ModuleLanguage scriptMatch = SYSTEM;
        ModuleLanguage fallback = SYSTEM;
        for (ModuleLanguage option : Messages.LANGUAGES) {
            if (option == SYSTEM || !option.locale.getLanguage().equals(locale.getLanguage())) continue;
            if (option.locale.equals(locale)) return option;
            if (scriptMatch == SYSTEM && script.equals(LocaleScripts.of(option.locale))) scriptMatch = option;
            if (fallback == SYSTEM) fallback = option;
        }
        return scriptMatch != SYSTEM ? scriptMatch : fallback;
    }

    static ModuleLanguage read(Context context) {
        LocaleList locales = context.getSystemService(LocaleManager.class).getApplicationLocales();
        return locales.isEmpty() ? SYSTEM : fromTag(locales.get(0).toLanguageTag());
    }

    void apply(Context context) {
        LocaleList locales = this == SYSTEM ? LocaleList.getEmptyLocaleList() : LocaleList.forLanguageTags(tag);
        context.getSystemService(LocaleManager.class).setApplicationLocales(locales);
    }
}
