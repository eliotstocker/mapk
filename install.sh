#!/usr/bin/env bash
set -euo pipefail

REPO="${MAPK_REPO:-eliotstocker/mapk}"
VERSION="${MAPK_VERSION:-latest}"
ASSET="mAPK-macos-arm64.zip"
CHECKSUMS="SHA256SUMS.txt"

OS="$(uname -s)"
ARCH="$(uname -m)"
if [ "$OS" != "Darwin" ] || [ "$ARCH" != "arm64" ]; then
    echo "Error: mAPK requires macOS on Apple Silicon (arm64). Detected: ${OS} ${ARCH}." >&2
    exit 1
fi

if [ -n "${MAPK_INSTALL_DIR:-}" ]; then
    INSTALL_DIR="$MAPK_INSTALL_DIR"
elif [ -d "/Applications" ] && [ -w "/Applications" ]; then
    INSTALL_DIR="/Applications"
else
    INSTALL_DIR="$HOME/Applications"
fi

if [ -n "${MAPK_BIN_DIR:-}" ]; then
    BIN_DIR="$MAPK_BIN_DIR"
elif [ -d "/opt/homebrew/bin" ] && [ -w "/opt/homebrew/bin" ]; then
    BIN_DIR="/opt/homebrew/bin"
elif [ -d "/usr/local/bin" ] && [ -w "/usr/local/bin" ]; then
    BIN_DIR="/usr/local/bin"
else
    BIN_DIR="$HOME/.local/bin"
fi

if [ "$VERSION" = "latest" ]; then
    BASE_URL="https://github.com/${REPO}/releases/latest/download"
else
    BASE_URL="https://github.com/${REPO}/releases/download/${VERSION}"
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "Downloading mAPK (${VERSION})..."
if [ -t 1 ]; then
    curl -fL --progress-bar -o "$TMP_DIR/$ASSET" "${BASE_URL}/${ASSET}"
else
    curl -fsSL -o "$TMP_DIR/$ASSET" "${BASE_URL}/${ASSET}"
fi

if curl -fsSL -o "$TMP_DIR/$CHECKSUMS" "${BASE_URL}/${CHECKSUMS}" 2>/dev/null; then
    EXPECTED_SHA="$(awk -v f="$ASSET" '$2 == f || $2 == ("*" f) { print $1; exit }' "$TMP_DIR/$CHECKSUMS")"
    if [ -n "$EXPECTED_SHA" ]; then
        ACTUAL_SHA="$(shasum -a 256 "$TMP_DIR/$ASSET" | awk '{ print $1 }')"
        if [ "$ACTUAL_SHA" != "$EXPECTED_SHA" ]; then
            echo "Error: SHA-256 checksum mismatch for ${ASSET}." >&2
            echo "  Expected: ${EXPECTED_SHA}" >&2
            echo "  Actual:   ${ACTUAL_SHA}" >&2
            exit 1
        fi
    fi
fi

echo "Extracting mAPK.app..."
mkdir -p "$TMP_DIR/extracted"
ditto -x -k "$TMP_DIR/$ASSET" "$TMP_DIR/extracted"

if [ ! -d "$TMP_DIR/extracted/mAPK.app" ]; then
    echo "Error: downloaded archive did not contain mAPK.app." >&2
    exit 1
fi

mkdir -p "$INSTALL_DIR"
DEST_APP="${INSTALL_DIR}/mAPK.app"
rm -rf "$DEST_APP"
mv "$TMP_DIR/extracted/mAPK.app" "$DEST_APP"
xattr -dr com.apple.quarantine "$DEST_APP" 2>/dev/null || true

LSREGISTER="/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister"
if [ -x "$LSREGISTER" ]; then
    "$LSREGISTER" -u "$DEST_APP" >/dev/null 2>&1 || true
    "$LSREGISTER" -f "$DEST_APP" >/dev/null 2>&1 || true
fi
qlmanage -r >/dev/null 2>&1 || true
qlmanage -r cache >/dev/null 2>&1 || true

CLI_TARGET="${DEST_APP}/Contents/Resources/runtime/mapk"
if [ -x "$CLI_TARGET" ]; then
    mkdir -p "$BIN_DIR"
    ln -sf "$CLI_TARGET" "${BIN_DIR}/mapk"
fi

echo ""
echo "mAPK installed successfully."
echo "  App: ${DEST_APP}"
if [ -L "${BIN_DIR}/mapk" ]; then
    echo "  CLI: ${BIN_DIR}/mapk"
    case ":${PATH}:" in
        *":${BIN_DIR}:"*) ;;
        *)
            echo ""
            echo "Note: ${BIN_DIR} is not on your PATH. Add it with:"
            echo "  export PATH=\"${BIN_DIR}:\$PATH\""
            ;;
    esac
fi
echo ""
echo "Double-click any .apk in Finder to install it, or run:"
echo "  mapk run path/to/app.apk"
