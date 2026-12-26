#!/usr/bin/env bash
# Build HyperDigest from source without aapt2.
#
# Rationale: Google only ships an x86_64 aapt2, this host is aarch64 and has no
# x86_64 runtime. resources/ and resources.arsc are therefore taken byte-for-byte
# from the official upstream release, and only AndroidManifest.xml is patched at the
# AXML level (versionCode 73, versionName 2.8.5-privacy-beta1, allowBackup=false, plus four
# unexported <activity> elements). Native libraries and the Xposed metadata are copied and
# hash-verified against that same official APK.
#
# The UI translations and the module version constants are generated from i18n/*.json
# and AndroidManifest.xml before javac, exactly like the upstream build.sh.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OFFICIAL_APK=${OFFICIAL_APK:?set OFFICIAL_APK to the upstream v2.3.6 release APK}
OFFICIAL_SHA256=784c3d4fd9bf9bfc46a5e48598694e70094123aa3ebc8ef2f74f65ae60cb48b3
ANDROID_JAR=${ANDROID_JAR:?set ANDROID_JAR to API 36 android.jar}
D8_JAR=${D8_JAR:?set D8_JAR to the R8/D8 JAR}
APKSIGNER_JAR=${APKSIGNER_JAR:-}
# Personal test signing. Secrets are never stored in this repository: export them
# in the shell (KS_PASS / KS_KEY_PASS) before running the build.
KEYSTORE=${KEYSTORE:-$HOME/.localai-personal-test/testkey.jks}
KS_ALIAS=${KS_ALIAS:-localai}
UNSIGNED_ONLY=${UNSIGNED_ONLY:-0}
DEBUG_BUILD=${DEBUG_BUILD:-0}
if [ "$DEBUG_BUILD" = 1 ]; then
    APK_NAME=${APK_NAME:-HyperDigest-v2.8.5-privacy-beta1-debug.apk}
else
    APK_NAME=${APK_NAME:-HyperDigest-v2.8.5-privacy-beta1.apk}
fi
OUT_DIR=${OUT_DIR:-$ROOT/.personal-test-output}

echo "[0/6] verify inputs"
[ "$(sha256sum "$OFFICIAL_APK" | awk '{print $1}')" = "$OFFICIAL_SHA256" ] || { echo "official APK digest mismatch" >&2; exit 1; }
for f in "$ANDROID_JAR" "$D8_JAR"; do [ -f "$f" ] || { echo "missing $f" >&2; exit 1; }; done
if [ "$UNSIGNED_ONLY" != 1 ]; then
    : "${APKSIGNER_JAR:?set APKSIGNER_JAR to the Android apksigner JAR}"
    : "${KS_PASS:?set KS_PASS in the environment}"
    KS_KEY_PASS=${KS_KEY_PASS:-$KS_PASS}
    for f in "$APKSIGNER_JAR" "$KEYSTORE"; do [ -f "$f" ] || { echo "missing $f" >&2; exit 1; }; done
fi
command -v zipalign >/dev/null || { echo "missing zipalign" >&2; exit 1; }

mkdir -p "$ROOT/.personal-test-build" "$OUT_DIR"
BUILD=$(mktemp -d "$ROOT/.personal-test-build/build.XXXXXXXX")
cleanup() {
    case "$BUILD" in
        "$ROOT"/.personal-test-build/build.*) rm -rf -- "$BUILD" ;;
    esac
}
trap cleanup EXIT
mkdir "$BUILD/classes" "$BUILD/dex"

echo "[1/6] javac"
python3 "$ROOT/tools/i18n.py" "$BUILD/gen/Messages.java"
if [ "$DEBUG_BUILD" = 1 ]; then
    python3 "$ROOT/tools/generate_version.py" --debug "$BUILD/gen/ModuleVersion.java"
else
    python3 "$ROOT/tools/generate_version.py" "$BUILD/gen/ModuleVersion.java"
fi
find "$ROOT/src" -name '*.java' | LC_ALL=C sort > "$BUILD/sources.txt"
printf '%s\n' "$BUILD/gen/Messages.java" "$BUILD/gen/ModuleVersion.java" >> "$BUILD/sources.txt"
javac --release 17 -encoding UTF-8 -nowarn \
    -cp "$ANDROID_JAR:$ROOT/libs/libxposed-api-102.jar" \
    -d "$BUILD/classes" @"$BUILD/sources.txt"

echo "[2/6] d8"
find "$BUILD/classes" -name '*.class' | LC_ALL=C sort > "$BUILD/classes.txt"
java -cp "$D8_JAR" com.android.tools.r8.D8 --release \
    --lib "$ANDROID_JAR" --classpath "$ROOT/libs/libxposed-api-102.jar" \
    --min-api 34 --output "$BUILD/dex" @"$BUILD/classes.txt"

echo "[3/6] patch manifest and assemble aligned APK"
mkdir -p "$BUILD/xposed"
cp -- "$ROOT/META-INF/xposed/java_init.list" "$ROOT/META-INF/xposed/scope.list" \
      "$ROOT/META-INF/xposed/module.prop" "$BUILD/xposed/"
if [ "$DEBUG_BUILD" = 1 ]; then
    AXML_DEBUG=1 python3 "$ROOT/tools/personal-test/patch-axml.py" "$OFFICIAL_APK" "$BUILD/patched.apk"
else
    python3 "$ROOT/tools/personal-test/patch-axml.py" "$OFFICIAL_APK" "$BUILD/patched.apk"
fi
python3 - "$BUILD" "$BUILD/patched.apk" "$BUILD/assembled.apk" <<'PY'
import os, struct, sys, zipfile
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
        if name == 'AndroidManifest.xml':
            blob = manifest
        elif name == 'classes.dex':
            blob = open(dex, 'rb').read()
        elif name.startswith('META-INF/xposed/'):
            # Entry class and scope must name this build's package, not the upstream one.
            local = os.path.join(build, 'xposed', os.path.basename(name))
            blob = open(local, 'rb').read() if os.path.isfile(local) else zin.read(name)
        else:
            blob = zin.read(name)
        zi = zipfile.ZipInfo(name, date_time=info.date_time)
        zi.compress_type = info.compress_type
        zi.external_attr = info.external_attr
        if zi.compress_type == zipfile.ZIP_STORED:
            # Android's alignment extra field stores the alignment before the padding.
            alignment = 16384 if name.startswith('lib/') and name.endswith('.so') else 4
            data_offset = zout.fp.tell() + 30 + len(name.encode('utf-8'))
            if data_offset % alignment:
                padding = (-(data_offset + 6)) % alignment
                zi.extra = struct.pack('<HHH', 0xD935, padding + 2, alignment) + bytes(padding)
        zout.writestr(zi, blob)
    if 'classes.dex' not in seen:
        zout.write(dex, 'classes.dex', compress_type=zipfile.ZIP_DEFLATED)
PY

echo "[4/6] verify ZIP alignment"
zipalign -c -p -v 4 "$BUILD/assembled.apk" >/dev/null

if [ "$UNSIGNED_ONLY" = 1 ]; then
    CANDIDATE="$BUILD/assembled.apk"
    OUTPUT_NAME="${APK_NAME%.apk}-unsigned.apk"
else
    echo "[5/6] sign (personal test key: ${KS_ALIAS})"
    export LOCALAI_KS_PASS="$KS_PASS"
    export LOCALAI_KEY_PASS="$KS_KEY_PASS"
    java -jar "$APKSIGNER_JAR" sign \
        --ks "$KEYSTORE" --ks-key-alias "$KS_ALIAS" \
        --ks-pass "env:LOCALAI_KS_PASS" --key-pass "env:LOCALAI_KEY_PASS" \
        --min-sdk-version 34 --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
        --v4-signing-enabled false --out "$BUILD/signed.apk" "$BUILD/assembled.apk"
    CANDIDATE="$BUILD/signed.apk"
    OUTPUT_NAME="$APK_NAME"
    java -jar "$APKSIGNER_JAR" verify --verbose "$CANDIDATE"
fi

echo "[6/6] verify native libraries and preserved contents"
python3 - "$CANDIDATE" "$OFFICIAL_APK" <<'PY'
import hashlib, os, struct, sys, zipfile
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
            if (info.header_offset + 30 + name_len + extra_len) % 16384:
                raise SystemExit('native entry not 16 KiB aligned: ' + info.filename)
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
XPOSED_DIR = os.path.join(os.path.dirname(os.path.abspath(apk)), 'xposed')
with zipfile.ZipFile(official) as ref, zipfile.ZipFile(apk) as z:
    for info in ref.infolist():
        if info.filename.startswith('META-INF/xposed/'):
            local = os.path.join(XPOSED_DIR, os.path.basename(info.filename))
            expect = open(local, 'rb').read() if os.path.isfile(local) else ref.read(info.filename)
            if z.read(info.filename) != expect:
                raise SystemExit('xposed metadata mismatch: ' + info.filename)
        elif info.filename.startswith(('lib/arm64-v8a/', 'res/', 'resources.arsc')):
            if hashlib.sha256(z.read(info.filename)).digest() != hashlib.sha256(ref.read(info.filename)).digest():
                raise SystemExit('content differs from official: ' + info.filename)
print('verified', apk, hashlib.sha256(open(apk, 'rb').read()).hexdigest())
PY
cp -- "$CANDIDATE" "$OUT_DIR/$OUTPUT_NAME"
printf 'Build complete: %s\n' "$OUT_DIR/$OUTPUT_NAME"
