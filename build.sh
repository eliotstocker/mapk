#!/usr/bin/env bash
set -euo pipefail

DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$DIR"

TEMURIN_TAG="jdk-21.0.13.1+2"
TEMURIN_VER="21.0.13.1_2"
TEMURIN_URL="https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk_aarch64_mac_hotspot_${TEMURIN_VER}.tar.gz"
TEMURIN_SHA256="48067f2b7c958ed104a9d8a5749be7d25220b0a356b4d2d1bcfaab3e16ad0b14"
AOSP_ROBOLECTRIC_VER="17-robolectric-16653203"
AOSP_JAR="libs/aosp/android-all-${AOSP_ROBOLECTRIC_VER}.jar"
JRE_MODULES="java.base,java.desktop,java.logging,java.management,java.naming,java.net.http,java.prefs,java.sql,java.xml,jdk.charsets,jdk.crypto.ec,jdk.localedata,jdk.unsupported,jdk.zipfs"

resolve_java_home() {
    if [ -n "${MAPK_JAVA_HOME:-}" ] && [ -x "$MAPK_JAVA_HOME/bin/javac" ]; then
        echo "$MAPK_JAVA_HOME"
        return 0
    fi
    if [ -x "$DIR/libs/jdk/Contents/Home/bin/javac" ]; then
        echo "$DIR/libs/jdk/Contents/Home"
        return 0
    fi
    local jh=""
    jh="$(/usr/libexec/java_home -v 21 --failfast 2>/dev/null || true)"
    if [ -n "$jh" ] && [ -x "$jh/bin/javac" ]; then
        echo "$jh"
        return 0
    fi
    for cand in \
        "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home" \
        "/usr/local/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"; do
        if [ -x "$cand/bin/javac" ]; then
            echo "$cand"
            return 0
        fi
    done
    jh="$(/usr/libexec/java_home -v 17 2>/dev/null || true)"
    if [ -n "$jh" ] && [ -x "$jh/bin/javac" ]; then
        echo "$jh"
        return 0
    fi
    return 1
}

download_if_missing() {
    local out="$1"
    local url="$2"
    if [ ! -f "$out" ]; then
        echo "Downloading $(basename "$out")..."
        curl -fsSL -L -o "$out.tmp" "$url"
        mv "$out.tmp" "$out"
    fi
}

mkdir -p libs/dex2jar libs/layoutlib/runtime libs/aosp build/classes build/layoutlib-classes native

if [ ! -x "libs/jdk/Contents/Home/bin/javac" ]; then
    echo "Downloading Eclipse Temurin ${TEMURIN_TAG} (macOS aarch64)..."
    mkdir -p libs/_tmp_jdk
    curl -fsSL -L -o libs/_tmp_jdk/temurin.tar.gz "$TEMURIN_URL"
    ACTUAL_SHA="$(shasum -a 256 libs/_tmp_jdk/temurin.tar.gz | awk '{print $1}')"
    if [ "$ACTUAL_SHA" != "$TEMURIN_SHA256" ]; then
        echo "Error: Temurin JDK checksum mismatch (expected $TEMURIN_SHA256, got $ACTUAL_SHA)" >&2
        rm -rf libs/_tmp_jdk
        exit 1
    fi
    rm -rf libs/jdk
    mkdir -p libs/jdk
    tar -xzf libs/_tmp_jdk/temurin.tar.gz -C libs/jdk --strip-components=1
    rm -rf libs/_tmp_jdk
fi

D2J_REQUIRED_JARS=(
    "dex-translator-v2.4.jar"
    "dex-reader-v2.4.jar"
    "dex-reader-api-v2.4.jar"
    "dex-ir-v2.4.jar"
    "asm-9.5.jar"
    "asm-tree-9.5.jar"
    "asm-commons-9.5.jar"
    "asm-analysis-9.5.jar"
)

D2J_MISSING=0
for jar in "${D2J_REQUIRED_JARS[@]}"; do
    if [ ! -f "libs/dex2jar/$jar" ]; then
        D2J_MISSING=1
        break
    fi
done

if [ "$D2J_MISSING" -eq 1 ]; then
    echo "Downloading dex2jar v2.4..."
    curl -L -f -o libs/dex-tools-v2.4.zip "https://github.com/pxb1988/dex2jar/releases/download/v2.4/dex-tools-v2.4.zip"
    unzip -q -o libs/dex-tools-v2.4.zip -d libs/_tmp_d2j
    for jar in "${D2J_REQUIRED_JARS[@]}"; do
        cp "libs/_tmp_d2j/dex-tools-v2.4/lib/$jar" libs/dex2jar/
    done
    rm -rf libs/_tmp_d2j libs/dex-tools-v2.4.zip
fi

#prune unused dex2jar/antlr/icu4j/javax.json jars from older workspaces
for existing in libs/dex2jar/*.jar; do
    base="$(basename "$existing")"
    keep=0
    for jar in "${D2J_REQUIRED_JARS[@]}"; do
        if [ "$base" = "$jar" ]; then
            keep=1
            break
        fi
    done
    if [ "$keep" -eq 0 ]; then
        rm -f "$existing"
    fi
done

if [ ! -f libs/sqlite-jdbc.jar ]; then
    echo "Downloading sqlite-jdbc..."
    curl -L -f -o libs/sqlite-jdbc.jar "https://repo1.maven.org/maven2/org/xerial/sqlite-jdbc/3.46.1.3/sqlite-jdbc-3.46.1.3.jar"
fi

GMAVEN="https://dl.google.com/dl/android/maven2"
MCENTRAL="https://repo1.maven.org/maven2"
LAYOUTLIB_VER="17.0.4"
LAYOUTLIB_API_VER="32.5.3"

download_if_missing "libs/layoutlib/layoutlib-${LAYOUTLIB_VER}.jar" \
    "${GMAVEN}/com/android/tools/layoutlib/layoutlib/${LAYOUTLIB_VER}/layoutlib-${LAYOUTLIB_VER}.jar"
download_if_missing "libs/layoutlib/layoutlib-api-${LAYOUTLIB_API_VER}.jar" \
    "${GMAVEN}/com/android/tools/layoutlib/layoutlib-api/${LAYOUTLIB_API_VER}/layoutlib-api-${LAYOUTLIB_API_VER}.jar"
download_if_missing "libs/layoutlib/common-${LAYOUTLIB_API_VER}.jar" \
    "${GMAVEN}/com/android/tools/common/${LAYOUTLIB_API_VER}/common-${LAYOUTLIB_API_VER}.jar"
download_if_missing "libs/layoutlib/annotations-${LAYOUTLIB_API_VER}.jar" \
    "${GMAVEN}/com/android/tools/annotations/${LAYOUTLIB_API_VER}/annotations-${LAYOUTLIB_API_VER}.jar"
download_if_missing "libs/layoutlib/kxml2-2.3.0.jar" \
    "${MCENTRAL}/net/sf/kxml/kxml2/2.3.0/kxml2-2.3.0.jar"
download_if_missing "libs/layoutlib/guava-33.4.0-jre.jar" \
    "${MCENTRAL}/com/google/guava/guava/33.4.0-jre/guava-33.4.0-jre.jar"
download_if_missing "libs/layoutlib/failureaccess-1.0.2.jar" \
    "${MCENTRAL}/com/google/guava/failureaccess/1.0.2/failureaccess-1.0.2.jar"

if [ ! -f "libs/layoutlib/runtime/data/mac-arm/lib64/libandroid_runtime.dylib" ]; then
    echo "Downloading and extracting layoutlib-runtime-${LAYOUTLIB_VER}-mac-arm..."
    RT_ZIP="libs/layoutlib/_runtime.jar"
    curl -fsSL -L -o "$RT_ZIP" \
        "${GMAVEN}/com/android/tools/layoutlib/layoutlib-runtime/${LAYOUTLIB_VER}/layoutlib-runtime-${LAYOUTLIB_VER}-mac-arm.jar"
    unzip -q -o "$RT_ZIP" -d libs/layoutlib/runtime
    rm -f "$RT_ZIP"
fi

if [ ! -d "libs/layoutlib/runtime/data/fonts" ]; then
    echo "Downloading and extracting layoutlib-resources-${LAYOUTLIB_VER}..."
    RES_ZIP="libs/layoutlib/_resources.jar"
    curl -fsSL -L -o "$RES_ZIP" \
        "${GMAVEN}/com/android/tools/layoutlib/layoutlib-resources/${LAYOUTLIB_VER}/layoutlib-resources-${LAYOUTLIB_VER}.jar"
    unzip -q -o "$RES_ZIP" "data/fonts/*" "data/res/*" -d libs/layoutlib/runtime
    rm -f "$RES_ZIP"
fi

download_if_missing "$AOSP_JAR" \
    "${MCENTRAL}/org/robolectric/android-all/${AOSP_ROBOLECTRIC_VER}/android-all-${AOSP_ROBOLECTRIC_VER}.jar"

JAVA_HOME="$(resolve_java_home)"
echo "Using JAVA_HOME=$JAVA_HOME"

if [ ! -f "libs/jre/lib/libjli.dylib" ] || [ "$(cat libs/jre/.modules 2>/dev/null || true)" != "$JRE_MODULES" ]; then
    echo "Building bundled jlink OpenJDK 21 runtime (libs/jre)..."
    rm -rf libs/jre
    "$JAVA_HOME/bin/jlink" \
        --add-modules "$JRE_MODULES" \
        --strip-debug \
        --no-man-pages \
        --no-header-files \
        --compress=zip-6 \
        --output libs/jre
    printf '%s\n' "$JRE_MODULES" > libs/jre/.modules
fi

if [ -f native/MacWebViewBridge.m ]; then
    echo "Compiling native/libmacbridge.dylib..."
    BRIDGE_SRCS=("native/MacWebViewBridge.m")
    if [ -f native/MacWindowChrome.m ]; then
        BRIDGE_SRCS+=("native/MacWindowChrome.m")
    fi
    if [ -f native/MacSystemBridge.m ]; then
        BRIDGE_SRCS+=("native/MacSystemBridge.m")
    fi
    if [ -f native/MacAudioCodec.c ]; then
        BRIDGE_SRCS+=("native/MacAudioCodec.c")
    fi
    if [ -f native/MacVideoCodec.m ]; then
        BRIDGE_SRCS+=("native/MacVideoCodec.m")
    fi
    clang -shared -fobjc-arc -arch arm64 \
        -framework Cocoa -framework QuartzCore -framework WebKit -framework UserNotifications \
        -framework AVFoundation -framework CoreLocation -framework Contacts \
        -framework EventKit -framework Photos -framework PhotosUI -framework CoreBluetooth \
        -framework iTunesLibrary -framework AudioToolbox -framework UniformTypeIdentifiers \
        -framework VideoToolbox -framework CoreMedia -framework CoreVideo \
        -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/darwin" \
        "${BRIDGE_SRCS[@]}" -o native/libmacbridge.dylib
fi

if [ -f native/MacAppLauncher.m ]; then
    echo "Compiling native/mapk-launcher..."
    clang -fobjc-arc -arch arm64 \
        -framework Foundation \
        -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/darwin" \
        native/MacAppLauncher.m -o native/mapk-launcher
fi

if [ -f native/MapkHostApp.m ]; then
    echo "Compiling native/mapk-host..."
    clang -fobjc-arc -arch arm64 \
        -framework Cocoa -framework Security -framework UniformTypeIdentifiers \
        native/MapkHostApp.m -o native/mapk-host
fi

if [ -f native/ElfLoaderBridge.c ]; then
    echo "Compiling native/libelfloader.dylib..."
    clang -shared -arch arm64 -O2 \
        -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/darwin" \
        native/bionic_shim.c native/elf_loader.c native/ElfLoaderBridge.c native/egl_gles_shim.c \
        -o native/libelfloader.dylib
fi

JAVA_FILES=()
while IFS= read -r -d '' file; do
    JAVA_FILES+=("$file")
done < <(find src -name "*.java" ! -path "src/mapk/layoutlib/*" -print0)

if [ "${#JAVA_FILES[@]}" -gt 0 ]; then
    if [ -z "${ANDROID_JAR:-}" ]; then
        if [ -f "$AOSP_JAR" ]; then
            ANDROID_JAR="$AOSP_JAR"
        else
            SDK_ROOT="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
            ANDROID_JAR="$(find "$SDK_ROOT/platforms" -name android.jar 2>/dev/null | sort -V | tail -n 1 || true)"
        fi
    fi

    if [ -n "$ANDROID_JAR" ] && [ -f "$ANDROID_JAR" ]; then
        echo "Generating Android fallback stubs from $ANDROID_JAR..."
        rm -rf build/tools build/android-stubs-raw.jar build/android-stubs.jar
        mkdir -p build/tools
        "$JAVA_HOME/bin/javac" --release 21 -encoding UTF-8 \
            -cp "libs/dex2jar/*" \
            -d build/tools \
            src/mapk/tools/AndroidStubGenerator.java
        if [ ! -f "libs/framework-res.jar" ] || [ "$ANDROID_JAR" -nt "libs/framework-res.jar" ]; then
            "$JAVA_HOME/bin/java" -cp "build/tools:libs/dex2jar/*" \
                mapk.tools.AndroidStubGenerator --extract-resources "$ANDROID_JAR" libs/framework-res.jar
        fi
        "$JAVA_HOME/bin/java" -cp "build/tools:libs/dex2jar/*" \
            mapk.tools.AndroidStubGenerator --generate "$ANDROID_JAR" build/android-stubs-raw.jar

        echo "Compiling ${#JAVA_FILES[@]} Java source files..."
        rm -rf build/classes/*
        "$JAVA_HOME/bin/javac" --release 21 -encoding UTF-8 \
            -cp "build/android-stubs-raw.jar:libs/dex2jar/*:libs/sqlite-jdbc.jar" \
            -d build/classes \
            "${JAVA_FILES[@]}"

        "$JAVA_HOME/bin/java" -cp "build/tools:libs/dex2jar/*" \
            mapk.tools.AndroidStubGenerator --finalize build/android-stubs-raw.jar build/classes build/android-stubs.jar
        rm -rf build/tools build/android-stubs-raw.jar
    else
        echo "Notice: Android framework jar not found; compiling without SDK fallback stubs."
        echo "Compiling ${#JAVA_FILES[@]} Java source files..."
        rm -rf build/classes/*
        "$JAVA_HOME/bin/javac" --release 21 -encoding UTF-8 \
            -cp "libs/dex2jar/*:libs/sqlite-jdbc.jar" \
            -d build/classes \
            "${JAVA_FILES[@]}"
    fi
    "$JAVA_HOME/bin/java" -cp "build/classes:libs/dex2jar/*" \
        mapk.tools.LayoutlibPatcher --patch-d2j \
        "libs/dex2jar/dex-translator-v2.4.jar" \
        build/classes
fi

LAYOUTLIB_FILES=()
if [ -d src/mapk/layoutlib ]; then
    while IFS= read -r -d '' file; do
        LAYOUTLIB_FILES+=("$file")
    done < <(find src/mapk/layoutlib -name "*.java" -print0)
fi

if [ "${#LAYOUTLIB_FILES[@]}" -gt 0 ]; then
    echo "Compiling ${#LAYOUTLIB_FILES[@]} layoutlib bridge files..."
    rm -rf build/layoutlib-classes/*
    "$JAVA_HOME/bin/javac" --release 21 -encoding UTF-8 \
        -cp "libs/layoutlib/*:build/classes:libs/dex2jar/*" \
        -d build/layoutlib-classes \
        "${LAYOUTLIB_FILES[@]}"
    "$JAVA_HOME/bin/java" -cp "build/classes:libs/dex2jar/*" \
        mapk.tools.LayoutlibPatcher \
        "libs/layoutlib/layoutlib-${LAYOUTLIB_VER}.jar" \
        build/layoutlib-classes
fi

"$JAVA_HOME/bin/java" -cp "build/classes" \
    mapk.tools.LicenseBundleGenerator \
    "$DIR" \
    build/licenses \
    "$TEMURIN_TAG" \
    "$AOSP_ROBOLECTRIC_VER" \
    "$LAYOUTLIB_VER"

echo "Build complete."
