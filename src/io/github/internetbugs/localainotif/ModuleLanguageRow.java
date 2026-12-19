package io.github.internetbugs.localainotif;

import static io.github.internetbugs.localainotif.UiText.tr;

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
                tr("模块语言", "Module language"),
                tr("不影响通知概括的语言。", "Recap language is set separately."),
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
        ModuleLanguage[] choices = ModuleLanguage.values();
        List<HyperSettingsUi.ChoiceItem> items = new ArrayList<>(choices.length);
        for (ModuleLanguage option : choices) {
            items.add(new HyperSettingsUi.ChoiceItem(option.label()));
        }
        HyperSettingsUi.showChoiceMenu(activity, palette, parts.row, items, selected.ordinal(), index -> {
            ModuleLanguage target = choices[index];
            if (saving || selected == target) return;
            saving = true;
            parts.row.setClickable(false);
            parts.value.setText(target.label());
            Bundle delta = new Bundle();
            delta.putString(Config.KEY_MODULE_LANGUAGE, target.tag);
            HyperSettingsUi.saveConfigAsync(activity, io, null, delta,
                    result -> finishSave(target), () -> finishSave(selected),
                    tr("无法保存模块语言", "Couldn’t save the module language"));
        });
    }

    private void finishSave(ModuleLanguage language) {
        selected = language;
        saving = false;
        parts.row.setClickable(true);
        parts.value.setText(selected.label());
    }
}
