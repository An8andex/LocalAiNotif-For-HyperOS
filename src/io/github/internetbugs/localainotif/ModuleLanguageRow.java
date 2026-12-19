package io.github.internetbugs.localainotif;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/** Language selection in More settings. Android recreates activities when the locale changes. */
final class ModuleLanguageRow {
    private final HyperSettingsUi.NavRowParts parts;
    private ModuleLanguage selected = ModuleLanguage.SYSTEM;
    private boolean saving;

    ModuleLanguageRow(Activity activity, HyperSettingsUi.Palette palette, Executor io) {
        parts = HyperSettingsUi.createDropdownRow(activity, palette,
                Messages.MODULE_LANGUAGE.get(),
                Messages.MODULE_LANGUAGE_HINT.get(),
                selected.label(), false, false);
        parts.row.setOnClickListener(v -> showMenu(activity, palette, io));
    }

    View view() {
        return parts.row;
    }

    void bind(Bundle config) {
        if (saving || !config.containsKey(Config.KEY_MODULE_LANGUAGE)) return;
        selected = ModuleLanguage.fromTag(config.getString(Config.KEY_MODULE_LANGUAGE));
        parts.value.setText(selected.label());
    }

    private void showMenu(Activity activity, HyperSettingsUi.Palette palette, Executor io) {
        if (saving) return;
        List<ModuleLanguage> choices = Messages.LANGUAGES;
        List<HyperSettingsUi.ChoiceItem> items = new ArrayList<>(choices.size());
        for (ModuleLanguage option : choices) {
            items.add(new HyperSettingsUi.ChoiceItem(option.label()));
        }
        HyperSettingsUi.showChoiceMenu(activity, palette, parts.row, items, choices.indexOf(selected), index -> {
            ModuleLanguage target = choices.get(index);
            if (saving || selected == target) return;
            saving = true;
            parts.row.setClickable(false);
            parts.value.setText(target.label());
            Bundle delta = new Bundle();
            delta.putString(Config.KEY_MODULE_LANGUAGE, target.tag);
            HyperSettingsUi.saveConfigAsync(activity, io, null, delta,
                    result -> finishSave(target), () -> finishSave(selected),
                    Messages.MODULE_LANGUAGE_ERROR.get());
        });
    }

    private void finishSave(ModuleLanguage language) {
        selected = language;
        saving = false;
        parts.row.setClickable(true);
        parts.value.setText(selected.label());
    }
}
