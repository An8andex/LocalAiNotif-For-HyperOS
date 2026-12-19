"""Generate compile-time module version constants from AndroidManifest.xml."""

import argparse
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="destination ModuleVersion.java")
    args = parser.parse_args()
    manifest = ET.parse(Path(__file__).resolve().parents[1] / "AndroidManifest.xml").getroot()
    android = "{http://schemas.android.com/apk/res/android}"
    code = manifest.get(android + "versionCode", "")
    name = manifest.get(android + "versionName", "")
    if not re.fullmatch(r"[1-9][0-9]*", code) or int(code) > 2**31 - 1:
        parser.error("android:versionCode must be a positive 32-bit integer")
    if not name.strip() or name.startswith("@"):
        parser.error("android:versionName must be a nonempty literal")

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(f"""// Generated from AndroidManifest.xml by tools/generate_version.py.
package io.github.internetbugs.localainotif;

final class ModuleVersion {{
    private ModuleVersion() {{}}

    static final int CODE = {code};
    static final String NAME = {json.dumps(name, ensure_ascii=False)};
}}
""", encoding="utf-8")


if __name__ == "__main__":
    main()
