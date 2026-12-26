#!/usr/bin/env bash
# Deterministic build of native/nukkit-native (Rust FFM acceleration library)
# into Maven target/classes/META-INF/native/nukkit/<os>-<arch>/libnukkit_native.{so,dylib}.
# Keeps src/main and git working tree 100% clean; gracefully skips if cargo is unavailable.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
CRATE_DIR="$PROJECT_DIR/native/nukkit-native"
OUT_ROOT="${1:-$PROJECT_DIR/target/classes/META-INF/native/nukkit}"
TARGET_DIR="${2:-$PROJECT_DIR/target/nukkit-native-build}"

if [ "${NUKKIT_SKIP_NATIVE_BUILD:-0}" = "1" ]; then
  echo "[nukkit-native] skipped via NUKKIT_SKIP_NATIVE_BUILD=1"
  exit 0
fi

if ! command -v cargo >/dev/null 2>&1; then
  if [ -x "$HOME/.cargo/bin/cargo" ]; then
    export PATH="$HOME/.cargo/bin:$PATH"
  else
    if [ "${NUKKIT_REQUIRE_NATIVE_BUILD:-0}" = "1" ]; then
      echo "[nukkit-native] error: cargo not found on PATH and NUKKIT_REQUIRE_NATIVE_BUILD=1" >&2
      exit 1
    fi
    echo "[nukkit-native] cargo not found on PATH; skipping native library build (Java fallback remains active)" >&2
    exit 0
  fi
fi

if [ ! -f "$CRATE_DIR/Cargo.toml" ]; then
  if [ "${NUKKIT_REQUIRE_NATIVE_BUILD:-0}" = "1" ]; then
    echo "[nukkit-native] error: crate missing at $CRATE_DIR and NUKKIT_REQUIRE_NATIVE_BUILD=1" >&2
    exit 1
  fi
  echo "[nukkit-native] crate missing at $CRATE_DIR; skipping" >&2
  exit 0
fi

UNAME_S="$(uname -s)"
UNAME_M="$(uname -m)"
case "$UNAME_S" in
  Linux)  OS_TAG="linux";  LIB_EXT="so" ;;
  Darwin) OS_TAG="darwin"; LIB_EXT="dylib" ;;
  *)
    if [ "${NUKKIT_REQUIRE_NATIVE_BUILD:-0}" = "1" ]; then
      echo "[nukkit-native] error: unsupported build OS $UNAME_S and NUKKIT_REQUIRE_NATIVE_BUILD=1" >&2
      exit 1
    fi
    echo "[nukkit-native] unsupported build OS $UNAME_S; skipping" >&2
    exit 0
    ;;
esac
case "$UNAME_M" in
  x86_64|amd64) ARCH_TAG="x86_64" ;;
  arm64|aarch64) ARCH_TAG="aarch64" ;;
  *)
    if [ "${NUKKIT_REQUIRE_NATIVE_BUILD:-0}" = "1" ]; then
      echo "[nukkit-native] error: unsupported build arch $UNAME_M and NUKKIT_REQUIRE_NATIVE_BUILD=1" >&2
      exit 1
    fi
    echo "[nukkit-native] unsupported build arch $UNAME_M; skipping" >&2
    exit 0
    ;;
esac

CARGO_HOME_DIR="${CARGO_HOME:-$HOME/.cargo}"
EXTRA_RUSTFLAGS="--remap-path-prefix=$CRATE_DIR=/src --remap-path-prefix=$CARGO_HOME_DIR=/cargo"
if [ "$OS_TAG" = "linux" ]; then
  EXTRA_RUSTFLAGS="$EXTRA_RUSTFLAGS -C link-arg=-Wl,--build-id=none"
fi
export RUSTFLAGS="${EXTRA_RUSTFLAGS}"
export CFLAGS="-ffile-prefix-map=$CRATE_DIR=/src -ffile-prefix-map=$CARGO_HOME_DIR=/cargo -fno-ident"
export SOURCE_DATE_EPOCH=1700000000
export CARGO_TARGET_DIR="$TARGET_DIR"

mkdir -p "$TARGET_DIR" "$OUT_ROOT/${OS_TAG}-${ARCH_TAG}"

if ! (
  cd "$CRATE_DIR"
  if ! cargo build --release --locked --offline --quiet 2>/dev/null; then
    cargo build --release --locked --quiet
  fi
); then
  if [ "${NUKKIT_REQUIRE_NATIVE_BUILD:-0}" = "1" ]; then
    echo "[nukkit-native] error: cargo build failed and NUKKIT_REQUIRE_NATIVE_BUILD=1" >&2
    exit 1
  fi
  echo "[nukkit-native] warning: cargo build failed; skipping native library (pure-Java fallback remains active)" >&2
  exit 0
fi

BUILT_LIB="$TARGET_DIR/release/libnukkit_native.${LIB_EXT}"
DEST_LIB="$OUT_ROOT/${OS_TAG}-${ARCH_TAG}/libnukkit_native.${LIB_EXT}"
cp -f "$BUILT_LIB" "$DEST_LIB"

if [ "$OS_TAG" = "linux" ] && command -v strip >/dev/null 2>&1; then
  strip --strip-unneeded "$DEST_LIB"
fi
chmod 0644 "$DEST_LIB"
echo "[nukkit-native] built $DEST_LIB ($(wc -c < "$DEST_LIB" | tr -d ' ') bytes)"
