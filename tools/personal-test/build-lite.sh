#!/usr/bin/env bash
# Build LocalAiNotif v2.3.0-fix.1 from source without aapt2.
#
# Rationale: Google only ships an x86_64 aapt2, this host is aarch64 and has no
# x86_64 runtime. resources/ and resources.arsc are therefore taken byte-for-byte
# from the official v2.3.0 release, and only AndroidManifest.xml is patched at the
# AXML level (versionCode 32, versionName 2.3.0-fix.1, allowBackup=false, plus one
# unexported <activity>). Native libraries and the Xposed metadata are copied and
# hash-verified against that same official APK.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OFFICIAL_APK=${OFFICIAL_APK:-/root/.dsh/attachments/v1/files/6b/6b4b4f6cd8476e792031f85354e27fc876ac1dca7e8abe8cecc0c039f13e42f7/LocalAiNotif-v2.3.0.apk}
OFFICIAL_SHA256=6b4b4f6cd8476e792031f85354e27fc876ac1dca7e8abe8cecc0c039f13e42f7
ANDROID_JAR=${ANDROID_JAR:-/root/workspace/aiNotif/tools/android-36/android.jar}
D8_JAR=${D8_JAR:-/root/workspace/aiNotif/tools/r8-9.5.35.jar}
APKSIGNER_JAR=${APKSIGNER_JAR:-/root/workspace/aiNotif/tools/android-14/lib/apksigner.jar}
# Personal test signing. Secrets are never stored in this repository: export them
# in the shell (KS_PASS / KS_KEY_PASS) before running the build.
KEYSTORE=${KEYSTORE:-$HOME/.localai-personal-test/testkey.jks}
KS_ALIAS=${KS_ALIAS:-localai}
KS_PASS=${KS_PASS:?set KS_PASS in the environment}
KS_KEY_PASS=${KS_KEY_PASS:-$KS_PASS}
APK_NAME=${APK_NAME:-LocalAiNotif-v2.3.0-fix.1.apk}
OUT_DIR=${OUT_DIR:-$ROOT/.personal-test-output}
BUILD=$ROOT/.personal-test-build

echo "[0/6] verify inputs"
[ "$(sha256sum "$OFFICIAL_APK" | awk '{print $1}')" = "$OFFICIAL_SHA256" ] || { echo "official APK digest mismatch" >&2; exit 1; }
for f in "$ANDROID_JAR" "$D8_JAR" "$APKSIGNER_JAR" "$KEYSTORE"; do [ -f "$f" ] || { echo "missing $f" >&2; exit 1; }; done
command -v zipalign >/dev/null || { echo "missing zipalign" >&2; exit 1; }

rm -rf "$BUILD"; mkdir -p "$BUILD/classes" "$BUILD/dex" "$OUT_DIR"

echo "[1/6] javac"
find "$ROOT/src" -name '*.java' | LC_ALL=C sort > "$BUILD/sources.txt"
javac --release 17 -encoding UTF-8 -nowarn \
    -cp "$ANDROID_JAR:$ROOT/libs/libxposed-api-102.jar" \
    -d "$BUILD/classes" @"$BUILD/sources.txt"

echo "[2/6] d8"
find "$BUILD/classes" -name '*.class' | LC_ALL=C sort > "$BUILD/classes.txt"
java -cp "$D8_JAR" com.android.tools.r8.D8 --release \
    --lib "$ANDROID_JAR" --classpath "$ROOT/libs/libxposed-api-102.jar" \
    --min-api 34 --output "$BUILD/dex" @"$BUILD/classes.txt"

echo "[3/6] patch manifest + assemble"
python3 "$ROOT/tools/personal-test/patch-axml.py" "$OFFICIAL_APK" "$BUILD/patched.apk"
python3 - "$BUILD" "$BUILD/patched.apk" "$BUILD/assembled.apk" <<'PY'
import os, sys, zipfile
build, patched, out = sys.argv[1:]
manifest = zipfile.ZipFile(patched).read('AndroidManifest.xml')
dex = os.path.join(build, 'dex', 'classes.dex')
if not os.path.isfile(dex):
    sys.exit('d8 produced no classes.dex')
with zipfile.ZipFile(patched) as zin, zipfile.ZipFile(out, 'w') as zout:
    seen = set()
    for info in zin.infolist():
        name = info.filename
        if name.startswith('META-INF/') and name.endswith(('.SF', '.RSA', '.DSA', '.EC')):
            continue
        if name == 'META-INF/MANIFEST.MF':
            continue
        seen.add(name)
        blob = andr = None
        if name == 'AndroidManifest.xml':
            blob = manifest
        elif name == 'classes.dex':
            blob = open(dex, 'rb').read()
        else:
            blob = zin.read(name)
        zi = zipfile.ZipInfo(name, date_time=info.date_time)
        zi.compress_type = info.compress_type
        zi.external_attr = info.external_attr
        zout.writestr(zi, blob)
    if 'classes.dex' not in seen:
        zout.write(dex, 'classes.dex', compress_type=zipfile.ZIP_DEFLATED)
PY

echo "[4/6] zipalign"
zipalign -f -p 4 "$BUILD/assembled.apk" "$BUILD/aligned.apk"
zipalign -c -p -v 4 "$BUILD/aligned.apk" >/dev/null

echo "[5/6] sign (personal test key: ${KS_ALIAS})"
export LOCALAI_KS_PASS="$KS_PASS"
export LOCALAI_KEY_PASS="$KS_KEY_PASS"
java -jar "$APKSIGNER_JAR" sign \
    --ks "$KEYSTORE" --ks-key-alias "$KS_ALIAS" \
    --ks-pass "env:LOCALAI_KS_PASS" --key-pass "env:LOCALAI_KEY_PASS" \
    --min-sdk-version 34 --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --out "$OUT_DIR/$APK_NAME" "$BUILD/aligned.apk"

echo "[6/6] verify"
java -jar "$APKSIGNER_JAR" verify --verbose "$OUT_DIR/$APK_NAME" | head -5
python3 - "$OUT_DIR/$APK_NAME" "$OFFICIAL_APK" <<'PY'
import hashlib, struct, sys, zipfile
apk, official = sys.argv[1:]
with zipfile.ZipFile(apk) as z:
    names = [i.filename for i in z.infolist()]
    if len(names) != len(set(names)):
        raise SystemExit('duplicate APK entries')
    if 'classes.dex' not in names:
        raise SystemExit('classes.dex missing')
    for info in z.infolist():
        if info.filename.startswith('lib/arm64-v8a/'):
            if info.compress_type != zipfile.ZIP_STORED:
                raise SystemExit('native entry compressed: ' + info.filename)
            with open(apk, 'rb') as f:
                f.seek(info.header_offset)
                head = f.read(30)
                name_len, extra_len = struct.unpack_from('<HH', head, 26)
            if (info.header_offset + 30 + name_len + extra_len) % 16:
                raise SystemExit('native entry not 16-byte aligned: ' + info.filename)
            blob = z.read(info)
            if blob[:4] != b'\x7fELF':
                raise SystemExit('native entry is not ELF: ' + info.filename)
            phoff = struct.unpack_from('<Q', blob, 32)[0]
            phentsize, phnum = struct.unpack_from('<HH', blob, 54)
            for p in range(phnum):
                pos = phoff + p * phentsize
                if struct.unpack_from('<I', blob, pos)[0] == 1:
                    if struct.unpack_from('<Q', blob, pos + 48)[0] < 16384:
                        raise SystemExit('ELF PT_LOAD below 16KiB: ' + info.filename)
with zipfile.ZipFile(official) as ref, zipfile.ZipFile(apk) as z:
    for info in ref.infolist():
        if info.filename.startswith(('META-INF/xposed/', 'lib/arm64-v8a/', 'res/', 'resources.arsc')):
            if hashlib.sha256(z.read(info.filename)).digest() != hashlib.sha256(ref.read(info.filename)).digest():
                raise SystemExit('content differs from official: ' + info.filename)
print('verified', apk, hashlib.sha256(open(apk, 'rb').read()).hexdigest())
PY
printf 'Build complete: %s\n' "$OUT_DIR/$APK_NAME"