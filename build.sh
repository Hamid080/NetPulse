#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

APP_DIR="$(cd "$(dirname "$0")" && pwd)"
ANDROID_JAR="$APP_DIR/../lmp-app/android.jar"
[ -f "$ANDROID_JAR" ] || ANDROID_JAR="/data/data/com.termux/files/home/lmp-app/android.jar"
BUILD_DIR="$APP_DIR/build"
GEN_DIR="$BUILD_DIR/gen"
CLASSES_DIR="$BUILD_DIR/classes"
DEX_DIR="$BUILD_DIR/dex"
KEYSTORE="$BUILD_DIR/netpulse.keystore"
OUT_APK="$BUILD_DIR/NetPulse.apk"

rm -rf "$GEN_DIR" "$CLASSES_DIR" "$DEX_DIR" "$BUILD_DIR/res.zip" "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/aligned.apk" "$OUT_APK" "$OUT_APK.idsig"
mkdir -p "$GEN_DIR" "$CLASSES_DIR" "$DEX_DIR"

# Auto-bump versionCode & versionName (X.Y -> X.(Y+1), rolling X.9 -> (X+1).0)
python3 - "$APP_DIR/AndroidManifest.xml" << 'PYEOF'
import re, sys
path = sys.argv[1]
with open(path, 'r', encoding='utf-8') as f:
    text = f.read()
mc = re.search(r'android:versionCode="(\d+)"', text)
mn = re.search(r'android:versionName="([^"]+)"', text)
if mc:
    new_code = int(mc.group(1)) + 1
    if mn and re.fullmatch(r'\d+\.\d+', mn.group(1)):
        major, minor = map(int, mn.group(1).split('.'))
        if minor >= 9:
            major += 1
            minor = 0
        else:
            minor += 1
        new_name = f"{major}.{minor}"
    else:
        new_name = "2.0"
    text = re.sub(r'android:versionCode="\d+"', f'android:versionCode="{new_code}"', text, count=1)
    text = re.sub(r'android:versionName="[^"]+"', f'android:versionName="{new_name}"', text, count=1)
    with open(path, 'w', encoding='utf-8') as f:
        f.write(text)
    print(f"[0/5] Bumped versionCode -> {new_code} (v{new_name})")
PYEOF

echo "[1/5] Compiling resources with aapt2..."
aapt2 compile --dir "$APP_DIR/res" -o "$BUILD_DIR/res.zip"

echo "[2/5] Linking resources & generating R.java..."
aapt2 link \
    -o "$BUILD_DIR/unsigned.apk" \
    -I "$ANDROID_JAR" \
    --manifest "$APP_DIR/AndroidManifest.xml" \
    --java "$GEN_DIR" \
    "$BUILD_DIR/res.zip"

echo "[3/5] Compiling Java sources..."
JAVA_FILES=()
while IFS= read -r f; do JAVA_FILES+=("$f"); done < <(find "$GEN_DIR" "$APP_DIR/src" -name "*.java" | sort)
javac \
    --release 11 \
    -cp "$ANDROID_JAR" \
    -d "$CLASSES_DIR" \
    "${JAVA_FILES[@]}"

echo "[4/5] Building classes.dex with d8..."
CLASS_FILES=()
while IFS= read -r f; do CLASS_FILES+=("$f"); done < <(find "$CLASSES_DIR" -name "*.class" | sort)
d8 \
    --min-api 26 \
    --lib "$ANDROID_JAR" \
    --output "$DEX_DIR" \
    "${CLASS_FILES[@]}"

echo "[5/5] Packaging, 4-byte aligning & signing NetPulse.apk..."
python3 - "$BUILD_DIR/unsigned.apk" "$DEX_DIR/classes.dex" "$BUILD_DIR/aligned.apk" << 'PYEOF'
import sys, zipfile

unsigned_apk, dex_path, aligned_apk = sys.argv[1], sys.argv[2], sys.argv[3]

def write_entry(zout, filename, data, compress_type):
    zi = zipfile.ZipInfo(filename, date_time=(2026, 1, 1, 0, 0, 0))
    zi.compress_type = compress_type
    zi.external_attr = 0o644 << 16
    if compress_type == zipfile.ZIP_STORED:
        header_off = zout.fp.tell()
        fn_len = len(filename.encode('utf-8'))
        data_off = header_off + 30 + fn_len
        pad = (4 - (data_off % 4)) % 4
        if pad:
            zi.extra = b'\x00' * pad
    zout.writestr(zi, data)

with zipfile.ZipFile(unsigned_apk, 'r') as zin, zipfile.ZipFile(aligned_apk, 'w') as zout:
    for info in zin.infolist():
        raw = zin.read(info.filename)
        comp = zipfile.ZIP_STORED if info.filename == 'resources.arsc' or info.compress_type == zipfile.ZIP_STORED else zipfile.ZIP_DEFLATED
        write_entry(zout, info.filename, raw, comp)
    with open(dex_path, 'rb') as df:
        write_entry(zout, 'classes.dex', df.read(), zipfile.ZIP_STORED)
PYEOF

if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -v \
        -keystore "$KEYSTORE" \
        -alias netpulse \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass netpulse -keypass netpulse \
        -dname "CN=NetPulse, OU=Mobile, O=NetPulse, L=Unknown, ST=Unknown, C=US" >/dev/null 2>&1
fi

apksigner sign \
    --ks "$KEYSTORE" \
    --ks-key-alias netpulse \
    --ks-pass pass:netpulse \
    --key-pass pass:netpulse \
    --out "$OUT_APK" \
    "$BUILD_DIR/aligned.apk"

apksigner verify "$OUT_APK"

python3 - "$OUT_APK" << 'PYEOF'
import sys, zipfile, struct
path = sys.argv[1]
with open(path, 'rb') as f:
    blob = f.read()
with zipfile.ZipFile(path, 'r') as z:
    names = set(z.namelist())
    for req in ('AndroidManifest.xml', 'resources.arsc', 'classes.dex'):
        assert req in names, f'Missing {req}'
    for info in z.infolist():
        if info.filename in ('resources.arsc', 'classes.dex') or info.compress_type == zipfile.ZIP_STORED:
            off = info.header_offset
            sig, ver, flag, comp, mt, md, crc, csz, usz, fnlen, exlen = struct.unpack_from('<IHHHHHIIIHH', blob, off)
            assert comp == 0, f'{info.filename} must be ZIP_STORED (got comp={comp})'
            data_off = off + 30 + fnlen + exlen
            assert data_off % 4 == 0, f'{info.filename} not 4-byte aligned (data_off={data_off})'
print('APK alignment & structure verified (resources.arsc + classes.dex stored & 4-byte aligned).')
PYEOF

if [ -d "/data/data/com.termux/files/home/storage/downloads" ]; then
    cp "$OUT_APK" "/data/data/com.termux/files/home/storage/downloads/NetPulse.apk"
    echo "COPIED TO: /storage/emulated/0/Download/NetPulse.apk"
fi

echo "SUCCESS: $OUT_APK"
ls -lh "$OUT_APK"
