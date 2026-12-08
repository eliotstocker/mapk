#!/usr/bin/env bash
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$DIR/.." && pwd)"
SDK_ROOT="${ANDROID_HOME:-$HOME/Library/Android/sdk}"

resolve_java_home() {
    if [ -n "${MAPK_JAVA_HOME:-}" ] && [ -x "$MAPK_JAVA_HOME/bin/java" ]; then
        echo "$MAPK_JAVA_HOME"
        return 0
    fi
    if [ -x "$ROOT/libs/jdk/Contents/Home/bin/java" ]; then
        echo "$ROOT/libs/jdk/Contents/Home"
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

resolve_android_jar() {
    local cand=""
    cand="$(ls -1 "$ROOT/libs/aosp"/android-all-*.jar 2>/dev/null | sort -V | tail -n 1 || true)"
    if [ -n "$cand" ] && [ -f "$cand" ]; then
        echo "$cand"
        return 0
    fi
    cand="$(find "$SDK_ROOT/platforms" -name android.jar 2>/dev/null | sort -V | tail -n 1 || true)"
    if [ -n "$cand" ] && [ -f "$cand" ]; then
        echo "$cand"
        return 0
    fi
    return 1
}

resolve_aapt2() {
    if [ -x "$ROOT/libs/build-tools/aapt2" ]; then
        echo "$ROOT/libs/build-tools/aapt2"
        return 0
    fi
    local cand=""
    cand="$(find "$SDK_ROOT/build-tools" -name aapt2 2>/dev/null | sort -V | tail -n 1 || true)"
    if [ -n "$cand" ] && [ -x "$cand" ]; then
        echo "$cand"
        return 0
    fi
    return 1
}

run_d8() {
    if [ -f "$ROOT/libs/build-tools/r8.jar" ]; then
        "$JAVA_HOME/bin/java" -cp "$ROOT/libs/build-tools/r8.jar" com.android.tools.r8.D8 "$@"
        return
    fi
    local cand=""
    cand="$(find "$SDK_ROOT/build-tools" -name d8 2>/dev/null | sort -V | tail -n 1 || true)"
    if [ -n "$cand" ] && [ -x "$cand" ]; then
        "$cand" "$@"
        return
    fi
    echo "Error: neither libs/build-tools/r8.jar nor Android SDK d8 found." >&2
    exit 1
}

JAVA_HOME="$(resolve_java_home)"
ANDROID_JAR="$(resolve_android_jar)"
AAPT2="$(resolve_aapt2)"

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

    run_d8 --min-api 26 --lib "$ANDROID_JAR" --output "$work/dex" "${class_files[@]}"

    cp "$work/unaligned.apk" "$out_apk"
    (cd "$work/dex" && zip -q -u "$out_apk" classes*.dex)
    echo "Built $out_apk"
}

build_androidx_apk() {
    local name="$1"
    local app_dir="$DIR/$name"
    local out_apk="$DIR/out/$2"
    local work="$DIR/_work/$name"
    local ax_dir="$ROOT/libs/androidx"
    local ax_work="$DIR/_work/_androidx"

    if [ ! -d "$ax_dir" ] || [ -z "$(ls -A "$ax_dir" 2>/dev/null)" ]; then
        echo "Skipping $name (libs/androidx not populated)."
        return 0
    fi

    rm -rf "$work" "$ax_work"
    mkdir -p "$work/gen" "$work/classes" "$work/dex" "$ax_work" "$DIR/out"

    local extra_pkgs=()
    local dep_res_zips=()
    local dep_jars=()

    for art in "$ax_dir"/*.jar; do
        [ -f "$art" ] || continue
        dep_jars+=("$art")
    done

    for aar in "$ax_dir"/*.aar; do
        [ -f "$aar" ] || continue
        local base
        base="$(basename "$aar" .aar)"
        local unpack="$ax_work/$base"
        mkdir -p "$unpack"
        unzip -q -o "$aar" -d "$unpack"
        if [ -f "$unpack/classes.jar" ]; then
            dep_jars+=("$unpack/classes.jar")
        fi
        if [ -d "$unpack/res" ] && [ -n "$(find "$unpack/res" -type f -print -quit 2>/dev/null)" ]; then
            "$AAPT2" compile --dir "$unpack/res" -o "$unpack/res.zip"
            dep_res_zips+=("$unpack/res.zip")
        fi
        if [ -f "$unpack/AndroidManifest.xml" ]; then
            local pkg
            pkg="$(python3 -c 'import sys, xml.etree.ElementTree as ET; print(ET.parse(sys.argv[1]).getroot().attrib.get("package", ""))' "$unpack/AndroidManifest.xml")"
            if [ -n "$pkg" ]; then
                extra_pkgs+=("$pkg")
            fi
        fi
    done

    "$AAPT2" compile --dir "$app_dir/res" -o "$work/app-res.zip"

    local link_args=(
        -I "$ANDROID_JAR"
        --manifest "$app_dir/AndroidManifest.xml"
        --java "$work/gen"
        --auto-add-overlay
        -o "$work/unaligned.apk"
    )
    if [ "${#extra_pkgs[@]}" -gt 0 ]; then
        local IFS=":"
        link_args+=(--extra-packages "${extra_pkgs[*]}")
    fi
    link_args+=("$work/app-res.zip")
    for rz in "${dep_res_zips[@]}"; do
        link_args+=("$rz")
    done
    "$AAPT2" link "${link_args[@]}"

    local cp_str="$ANDROID_JAR"
    for j in "${dep_jars[@]}"; do
        cp_str="$cp_str:$j"
    done

    local java_files=()
    while IFS= read -r -d '' f; do
        java_files+=("$f")
    done < <(find "$work/gen" "$app_dir/src" -name "*.java" -print0)

    "$JAVA_HOME/bin/javac" --release 11 -encoding UTF-8 \
        -cp "$cp_str" \
        -d "$work/classes" \
        "${java_files[@]}"

    local class_files=()
    while IFS= read -r -d '' f; do
        class_files+=("$f")
    done < <(find "$work/classes" -name "*.class" -print0)

    run_d8 --min-api 26 --lib "$ANDROID_JAR" --output "$work/dex" "${class_files[@]}" "${dep_jars[@]}"

    cp "$work/unaligned.apk" "$out_apk"
    (cd "$work/dex" && zip -q -u "$out_apk" classes*.dex)
    echo "Built $out_apk"
}

make_icon "$DIR/notes-apk/res/drawable/ic_launcher.png" 37 99 235
make_icon "$DIR/browser-apk/res/drawable/ic_launcher.png" 15 118 110
make_icon "$DIR/bench-apk/res/drawable/ic_launcher.png" 234 88 12
make_icon "$DIR/fragments-apk/res/drawable/ic_launcher.png" 124 58 237

build_apk "notes-apk" "notes.apk"
build_apk "browser-apk" "browser.apk"
build_apk "bench-apk" "bench.apk"
build_androidx_apk "fragments-apk" "fragments.apk"
