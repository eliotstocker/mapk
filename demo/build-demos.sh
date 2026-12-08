#!/usr/bin/env bash
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
SDK_ROOT="$HOME/Library/Android/sdk"
ANDROID_JAR="$SDK_ROOT/platforms/android-33/android.jar"
BUILD_TOOLS="$SDK_ROOT/build-tools/36.0.0"
AAPT2="$BUILD_TOOLS/aapt2"
D8="$BUILD_TOOLS/d8"
resolve_java_home() {
    if [ -n "${MAPK_JAVA_HOME:-}" ] && [ -x "$MAPK_JAVA_HOME/bin/java" ]; then
        echo "$MAPK_JAVA_HOME"
        return 0
    fi
    local jh=""
    jh="$(/usr/libexec/java_home -v 21 --failfast 2>/dev/null || true)"
    if [ -n "$jh" ] && [ -x "$jh/bin/java" ]; then
        echo "$jh"
        return 0
    fi
    for cand in \
        "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home" \
        "/usr/local/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"; do
        if [ -x "$cand/bin/java" ]; then
            echo "$cand"
            return 0
        fi
    done
    jh="$(/usr/libexec/java_home -v 17 2>/dev/null || true)"
    if [ -n "$jh" ] && [ -x "$jh/bin/java" ]; then
        echo "$jh"
        return 0
    fi
    return 1
}
JAVA_HOME="$(resolve_java_home)"

make_icon() {
    local out_png="$1"
    local r="$2"
    local g="$3"
    local b="$4"
    mkdir -p "$(dirname "$out_png")"
    python3 - "$out_png" "$r" "$g" "$b" << 'PY'
import sys, struct, zlib
out_path, r, g, b = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
w, h = 128, 128
rows = []
for y in range(h):
    row = bytearray([0])
    for x in range(w):
        dx = abs(x - 63.5)
        dy = abs(y - 63.5)
        if dx < 48 and dy < 48:
            row.extend((r, g, b, 255))
        else:
            row.extend((0, 0, 0, 0))
    rows.append(bytes(row))
raw = b''.join(rows)
def chunk(tag, data):
    return struct.pack('>I', len(data)) + tag + data + struct.pack('>I', zlib.crc32(tag + data) & 0xffffffff)
ihdr = struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)
png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', ihdr) + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b'')
with open(out_path, 'wb') as f:
    f.write(png)
PY
}

build_apk() {
    local name="$1"
    local app_dir="$DIR/$name"
    local out_apk="$DIR/out/$2"
    local work="$DIR/_work/$name"

    rm -rf "$work"
    mkdir -p "$work/gen" "$work/classes" "$work/dex" "$DIR/out"

    "$AAPT2" compile --dir "$app_dir/res" -o "$work/res.zip"
    "$AAPT2" link \
        -I "$ANDROID_JAR" \
        --manifest "$app_dir/AndroidManifest.xml" \
        --java "$work/gen" \
        -o "$work/unaligned.apk" \
        "$work/res.zip"

    local java_files=()
    while IFS= read -r -d '' f; do
        java_files+=("$f")
    done < <(find "$work/gen" "$app_dir/src" -name "*.java" -print0)

    "$JAVA_HOME/bin/javac" --release 11 -encoding UTF-8 \
        -cp "$ANDROID_JAR" \
        -d "$work/classes" \
        "${java_files[@]}"

    local class_files=()
    while IFS= read -r -d '' f; do
        class_files+=("$f")
    done < <(find "$work/classes" -name "*.class" -print0)

    "$D8" --min-api 26 --lib "$ANDROID_JAR" --output "$work/dex" "${class_files[@]}"

    cp "$work/unaligned.apk" "$out_apk"
    (cd "$work/dex" && zip -q -u "$out_apk" classes*.dex)
    echo "Built $out_apk"
}

make_icon "$DIR/notes-apk/res/drawable/ic_launcher.png" 37 99 235
make_icon "$DIR/browser-apk/res/drawable/ic_launcher.png" 15 118 110
make_icon "$DIR/bench-apk/res/drawable/ic_launcher.png" 234 88 12

build_apk "notes-apk" "notes.apk"
build_apk "browser-apk" "browser.apk"
build_apk "bench-apk" "bench.apk"
