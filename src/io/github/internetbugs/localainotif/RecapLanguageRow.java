package io.github.internetbugs.localainotif;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;

import java.util.List;
import java.util.concurrent.Executor;

/** This choice changes generated single-notification recaps only. */
final class RecapLanguageRow {
    private final HyperSettingsUi.NavRowParts parts;
    private boolean usePhone = Config.DEFAULT_RECAP_USE_PHONE_LANGUAGE;
    private boolean saving;

    RecapLanguageRow(Activity activity, HyperSettingsUi.Palette palette, Executor io) {
        parts = HyperSettingsUi.createDropdownRow(activity, palette,
                Messages.RECAP_LANGUAGE.get(), Messages.RECAP_LANGUAGE_HINT.get(),
                UiText.recapLanguage(usePhone), false, false);
        parts.row.setOnClickListener(v -> showMenu(activity, palette, io));
    }

    View view() {
        return parts.row;
    }

    void bind(Bundle config) {
        if (saving) return;
        usePhone = config.getBoolean(Config.KEY_RECAP_USE_PHONE_LANGUAGE, Config.DEFAULT_RECAP_USE_PHONE_LANGUAGE);
        parts.value.setText(UiText.recapLanguage(usePhone));
    }

    private void showMenu(Activity activity, HyperSettingsUi.Palette palette, Executor io) {
        if (saving) return;
        List<HyperSettingsUi.ChoiceItem> items = List.of(
                new HyperSettingsUi.ChoiceItem(UiText.withDefault(
                        UiText.recapLanguage(true), Config.DEFAULT_RECAP_USE_PHONE_LANGUAGE)),
                new HyperSettingsUi.ChoiceItem(UiText.withDefault(
                        UiText.recapLanguage(false), !Config.DEFAULT_RECAP_USE_PHONE_LANGUAGE)));
        HyperSettingsUi.showChoiceMenu(activity, palette, parts.row, items, usePhone ? 0 : 1, index -> {
            boolean target = index == 0;
            if (saving || target == usePhone) return;
            saving = true;
            parts.row.setClickable(false);
            parts.value.setText(UiText.recapLanguage(target));
            Bundle delta = new Bundle();
            delta.putBoolean(Config.KEY_RECAP_USE_PHONE_LANGUAGE, target);
            HyperSettingsUi.saveConfigAsync(activity, io, "LocalAiNotif-recap-language", delta,
                    result -> finishSave(target), () -> finishSave(usePhone), Messages.RECAP_LANGUAGE_ERROR.get());
        });
    }

    private void finishSave(boolean target) {
        usePhone = target;
        saving = false;
        parts.row.setClickable(true);
        parts.value.setText(UiText.recapLanguage(target));
    }
}
