"""Check catalog validation without an Android SDK."""

import contextlib
import io
import json
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import i18n


class CatalogTest(unittest.TestCase):
    def test_missing_translation_uses_english(self):
        catalogs = {"en": {"_name": "English", "test": "Hello"}, "fr": {"_name": "Français"}}
        with contextlib.redirect_stderr(io.StringIO()) as warnings:
            i18n.validate(catalogs)
        self.assertIn("test", warnings.getvalue())
        self.assertIn('new UiText("Hello", "Hello")', i18n.generate(catalogs))
        with self.assertRaises(ValueError):
            i18n.validate(catalogs, strict=True)

    def test_duplicate_or_unknown_keys_fail(self):
        with self.assertRaises(ValueError):
            json.loads('{"key":"a","key":"b"}', object_pairs_hook=i18n.unique)
        with self.assertRaises(ValueError):
            i18n.validate({"en": {"_name": "English"}, "fr": {"_name": "Français", "bad": "x"}})

    def test_arguments_and_percent_signs(self):
        self.assertEqual(i18n.signature("%s (%d%%)"), i18n.signature("%2$d%% %1$s"))
        for invalid in ["%s", "%d %s", "%s %d %q", "%s %d%"]:
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                i18n.validate({"en": {"_name": "English", "progress": "%s (%d%%)"},
                               "fr": {"_name": "Français", "progress": invalid}})

    def test_android_labels_match_catalogs(self):
        for folder, tag in [("values", "en"), ("values-en", "en"), ("values-zh", "zh-CN"),
                            ("values-b+zh+Hant", "zh-Hant"), ("values-ja", "ja"), ("values-ko", "ko")]:
            strings = json.loads((i18n.ROOT / "i18n" / (tag + ".json")).read_text(encoding="utf-8"))
            xml = i18n.ET.parse(i18n.ROOT / "res" / folder / "strings.xml")
            for key in ["app_name", "reduce_interruptions"]:
                self.assertEqual(xml.findtext(f"string[@name='{key}']"), strings[key])


if __name__ == "__main__":
    unittest.main()
