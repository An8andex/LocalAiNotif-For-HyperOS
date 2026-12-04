#!/usr/bin/env bash
# Reproducible personal-test builder for v2.2.0-fix/code29.
# Does not modify upstream build.sh, source files, dist/, signing files, or host packages.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
"${PYTHON:-python3}" - "$ROOT/AndroidManifest.xml" "$ROOT/src/io/github/internetbugs/localainotif/Config.java" <<'PY'
import re, sys
manifest, config = [open(p, encoding='utf-8').read() for p in sys.argv[1:]]
def required(text, pattern, label):
    if not re.search(pattern, text): raise SystemExit('missing '+label)
required(manifest, r'android:versionCode="29"', 'versionCode=29 (use the v2.2.0-fix source checkout)')
required(manifest, r'android:versionName="2\.2\.0-fix"', 'versionName=2.2.0-fix')
required(manifest, r'android:allowBackup="false"', 'allowBackup=false')
required(manifest, r'android:name="\.ApiSettingsActivity"\s+android:exported="false"', 'unexported ApiSettingsActivity')
required(config, r'MODULE_VERSION_CODE\s*=\s*29\s*;', 'Config version code 29')
required(config, r'MODULE_VERSION_NAME\s*=\s*"2\.2\.0-fix"\s*;', 'Config version name')
PY

SCRATCH_ROOT=${SCRATCH:-"$ROOT/.personal-test-scratch"}
OUT_DIR=${OUT_DIR:-"$ROOT/.personal-test-output"}
OFFICIAL_APK=${OFFICIAL_APK:-/root/.dsh/attachments/v1/files/11/1169225960fb6c96b9231c3d5a6b062f231483b520a8b22cdf65415fca410c73/LocalAiNotif-v2.2.0.apk}
OFFICIAL_SHA256=1169225960fb6c96b9231c3d5a6b062f231483b520a8b22cdf65415fca410c73
ANDROID_JAR=${ANDROID_JAR:?Set ANDROID_JAR to API 36 android.jar}
AAPT2=${AAPT2:?Set AAPT2 to native ARM64 aapt2 or a verified XML-compatible replacement}
D8=${D8:?Set D8 to d8 or the d8.jar launcher}
ZIPALIGN=${ZIPALIGN:-$(command -v zipalign || true)}
APKSIGNER_JAR=${APKSIGNER_JAR:?Set APKSIGNER_JAR to build-tools apksigner.jar}
SIGNING_CONFIG=${SIGNING_CONFIG:?Set SIGNING_CONFIG outside this deliverable}
PYTHON=${PYTHON:-python3}
LIBXPOSED="$ROOT/libs/libxposed-api-102.jar"
EXPECTED_PACKAGE=io.github.internetbugs.localainotif
EXPECTED_VERSION=2.2.0-fix
EXPECTED_CODE=29

fail(){ echo "ERROR: $*" >&2; exit 1; }
need_file(){ [ -f "$1" ] || fail "missing file: $1"; }
need_file "$ANDROID_JAR"; need_file "$LIBXPOSED"; need_file "$OFFICIAL_APK"; need_file "$APKSIGNER_JAR"
[ -n "$ZIPALIGN" ] || fail 'ZIPALIGN is unset and zipalign was not found'
need_file "$ZIPALIGN"; need_file "$AAPT2"; need_file "$D8"; need_file "$SIGNING_CONFIG"
[ "$(sha256sum "$OFFICIAL_APK" | awk '{print $1}')" = "$OFFICIAL_SHA256" ] || fail 'official APK digest mismatch'
[ "$(uname -m)" = aarch64 ] || { [ -n "${AAPT2_COMPAT_ASSERTION:-}" ] || fail 'native ARM64 aapt2 required on non-ARM64 host; set AAPT2_COMPAT_ASSERTION to a verified XML-library assertion'; }
[ -f "$ROOT/src/io/github/internetbugs/localainotif/ApiSettingsActivity.java" ] || fail 'ApiSettingsActivity.java is not present yet'


mkdir -p -- "$SCRATCH_ROOT" "$OUT_DIR"
SCRATCH_ROOT=$(cd -- "$SCRATCH_ROOT" && pwd -P)
SCRATCH=$(mktemp -d "$SCRATCH_ROOT/localainotif-v220.XXXXXXXX")
cleanup() {
    if [[ "$(dirname -- "${SCRATCH:?}")" == "$SCRATCH_ROOT" && "$(basename -- "$SCRATCH")" == localainotif-v220.* ]]; then
        rm -rf -- "$SCRATCH"
    fi
}
trap cleanup EXIT
mkdir -p "$SCRATCH/src" "$SCRATCH/res" "$SCRATCH/classes" "$SCRATCH/dex" "$SCRATCH/gen"
cp -a "$ROOT/src/." "$SCRATCH/src/"
cp -a "$ROOT/res/." "$SCRATCH/res/"
cp -a "$ROOT/META-INF" "$SCRATCH/META-INF"
cp "$ROOT/AndroidManifest.xml" "$SCRATCH/AndroidManifest.xml"

"$AAPT2" compile --dir "$SCRATCH/res" -o "$SCRATCH/res.zip"
"$AAPT2" link -I "$ANDROID_JAR" --manifest "$SCRATCH/AndroidManifest.xml" --java "$SCRATCH/gen" -o "$SCRATCH/unsigned.apk" "$SCRATCH/res.zip"
find "$SCRATCH/src" -name '*.java' -print | LC_ALL=C sort > "$SCRATCH/sources.txt"
javac --release 17 -encoding UTF-8 -cp "$ANDROID_JAR:$LIBXPOSED" -d "$SCRATCH/classes" @"$SCRATCH/sources.txt"
find "$SCRATCH/classes" -name '*.class' -print | LC_ALL=C sort > "$SCRATCH/classes.txt"
if [[ "$D8" == *.jar ]]; then java -cp "$D8" com.android.tools.r8.D8 --release --lib "$ANDROID_JAR" --classpath "$LIBXPOSED" --min-api 34 --output "$SCRATCH/dex" @"$SCRATCH/classes.txt"; else "$D8" --release --lib "$ANDROID_JAR" --classpath "$LIBXPOSED" --min-api 34 --output "$SCRATCH/dex" @"$SCRATCH/classes.txt"; fi
"$PYTHON" - "$SCRATCH" "$OFFICIAL_APK" <<'PY'
import hashlib, os, sys, zipfile
bd, official = sys.argv[1:]
out=os.path.join(bd,'assembled.apk')
with zipfile.ZipFile(os.path.join(bd,'unsigned.apk')) as zin, zipfile.ZipFile(out,'w') as zout:
    seen=set()
    for i in zin.infolist():
        if i.filename in seen: raise SystemExit('duplicate resource entry '+i.filename)
        seen.add(i.filename); zout.writestr(i, zin.read(i.filename))
    dex=sorted(x for x in os.listdir(os.path.join(bd,'dex')) if x.endswith('.dex'))
    if not dex: raise SystemExit('d8 produced no dex')
    for n in dex:
        name='classes.dex' if n == 'classes.dex' else n
        if name in seen: raise SystemExit('duplicate '+name)
        seen.add(name); zout.write(os.path.join(bd,'dex',n), name, compress_type=zipfile.ZIP_DEFLATED)
    with zipfile.ZipFile(official) as ref:
        for i in ref.infolist():
            if i.filename.startswith('META-INF/xposed/'):
                if i.filename in seen: raise SystemExit('duplicate '+i.filename)
                seen.add(i.filename); zout.writestr(i, ref.read(i.filename), compress_type=zipfile.ZIP_STORED)
            if i.filename.startswith('lib/arm64-v8a/'):
                if i.filename in seen: raise SystemExit('duplicate '+i.filename)
                data=ref.read(i.filename)
                seen.add(i.filename); zout.writestr(i, data, compress_type=zipfile.ZIP_STORED)
PY
"$ZIPALIGN" -f -P 16 4 "$SCRATCH/assembled.apk" "$SCRATCH/aligned.apk"
"$ZIPALIGN" -c -P 16 -v 4 "$SCRATCH/aligned.apk" >/dev/null
APK="$OUT_DIR/LocalAiNotif-v2.2.0-fix-code29.apk"
"$PYTHON" - "$APKSIGNER_JAR" "$SIGNING_CONFIG" "$SCRATCH/aligned.apk" "$APK" <<'PY'
import json, os, subprocess, sys
jar, config, source, out = sys.argv[1:]
cfg=json.load(open(config, encoding='utf-8')); base=os.path.dirname(os.path.abspath(config))
ks=os.path.join(base,cfg['keystore']); alias=cfg['key_alias']
env=os.environ.copy(); env['LOCALAI_STORE_PASS']=cfg['store_password']; env['LOCALAI_KEY_PASS']=cfg.get('key_password',cfg['store_password'])
cmd=['java','-jar',jar,'sign','--ks',ks,'--ks-key-alias',alias,'--ks-pass','env:LOCALAI_STORE_PASS','--key-pass','env:LOCALAI_KEY_PASS','--out',out,source]
subprocess.run(cmd,env=env,check=True)
subprocess.run(['java','-jar',jar,'verify','--verbose',out],check=True)
PY
"$PYTHON" - "$APK" "$OFFICIAL_APK" <<'PY'
import hashlib, os, struct, sys, zipfile
apk, official=sys.argv[1:]
with zipfile.ZipFile(apk) as z:
    names=[i.filename for i in z.infolist()]
    if len(names)!=len(set(names)): raise SystemExit('duplicate APK entries')
    for i in z.infolist():
        if i.filename.startswith('lib/arm64-v8a/'):
            if i.compress_type != zipfile.ZIP_STORED: raise SystemExit('native compression failure: '+i.filename)
            with open(apk,'rb') as f:
                f.seek(i.header_offset); header=f.read(30)
                name_len, extra_len=struct.unpack_from('<HH',header,26)
                data_offset=i.header_offset+30+name_len+extra_len
            if data_offset % 16 != 0: raise SystemExit('zip native data alignment failure: '+i.filename)
            blob=z.read(i)
            if blob[:4] != b'\x7fELF': raise SystemExit('native entry is not ELF: '+i.filename)
            cls, endian=blob[4], blob[5]
            if cls != 2 or endian != 1: raise SystemExit('expected ELF64 little-endian native: '+i.filename)
            phoff=struct.unpack_from('<Q',blob,32)[0]; phentsize,phnum=struct.unpack_from('<HH',blob,54)
            for p in range(phnum):
                pos=phoff+p*phentsize
                if struct.unpack_from('<I',blob,pos)[0] == 1:
                    align=struct.unpack_from('<Q',blob,pos+48)[0]
                    if align < 16384: raise SystemExit('ELF PT_LOAD below 16KiB alignment: '+i.filename)
    if 'classes.dex' not in names: raise SystemExit('classes.dex missing')
with zipfile.ZipFile(official) as ref, zipfile.ZipFile(apk) as z:
    for i in ref.infolist():
        if i.filename.startswith('META-INF/xposed/'):
            if hashlib.sha256(z.read(i.filename)).digest()!=hashlib.sha256(ref.read(i.filename)).digest(): raise SystemExit('metadata mismatch '+i.filename)
    for i in ref.infolist():
        if i.filename.startswith('lib/arm64-v8a/'):
            if hashlib.sha256(z.read(i.filename)).digest()!=hashlib.sha256(ref.read(i.filename)).digest(): raise SystemExit('native mismatch '+i.filename)
print('verified',apk,hashlib.sha256(open(apk,'rb').read()).hexdigest())
PY
printf 'Build complete: %s\n' "$APK"
