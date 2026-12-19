package io.github.internetbugs.localainotif;

import android.app.LocaleManager;
import android.content.Context;
import android.os.LocaleList;

import java.util.Locale;

/** Android persists the app locale. An empty locale list restores the phone's language. */
enum ModuleLanguage {
    SYSTEM(""), CHINESE("zh-CN"), ENGLISH("en");

    final String tag;

    ModuleLanguage(String tag) {
        this.tag = tag;
    }

    String label() {
        return switch (this) {
            case SYSTEM -> UiText.tr("跟随系统", "System default");
            case CHINESE -> "简体中文";
            case ENGLISH -> "English";
        };
    }

    static ModuleLanguage fromTag(String tag) {
        if (tag == null || tag.isEmpty()) return SYSTEM;
        return switch (Locale.forLanguageTag(tag).getLanguage()) {
            case "zh" -> CHINESE;
            case "en" -> ENGLISH;
            default -> SYSTEM;
        };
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
