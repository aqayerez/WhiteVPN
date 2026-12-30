#!/usr/bin/env bash
# Build the pinned WhiteAestherMobile Android JNI cdylib for upstream-supported ABIs.
# This packages an inert native library only; WhiteVPN does not call it yet.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
UPSTREAM_URL="https://github.com/WhiteDNS/WhiteAestherMobile.git"
UPSTREAM_REV="092d568cd866f4225b6970e315bfbbe58b193bec"
DEFAULT_ABIS="armeabi-v7a,arm64-v8a,x86_64"
ABIS="${AETHER_ABIS:-$DEFAULT_ABIS}"
SOURCE_DIR="$ROOT/app/build/aether-upstream"
OUTPUT_DIR="$ROOT/app/build/generated/aether/jniLibs"

fail() { printf 'Aether native build: %s\n' "$*" >&2; exit 1; }

command -v git >/dev/null || fail 'git is required.'
command -v rustup >/dev/null || fail 'rustup is required.'
command -v cargo >/dev/null || fail 'Rust 1.98.0 cargo is required.'
command -v cargo-ndk >/dev/null || fail 'cargo-ndk 3.5.4 is required (install with: cargo install cargo-ndk --version 3.5.4 --locked).'
# Prefer the executable's own version output, but verify Cargo's installed-package
# record too: some runner environments expose a wrapper that exits without stdout.
cargo_ndk_version="$(cargo-ndk --version 2>&1 || true)"
if [[ "$cargo_ndk_version" != *"3.5.4"* ]]; then
    installed_cargo_packages="$(cargo install --list 2>/dev/null || true)"
    grep -Eq '^cargo-ndk v3\.5\.4:' <<< "$installed_cargo_packages" ||
        fail "cargo-ndk 3.5.4 is required; CLI reported: ${cargo_ndk_version:-no output}"
fi

# Validate ABI input before fetching source or creating build outputs.
IFS=',' read -r -a requested_abis <<< "$ABIS"
((${#requested_abis[@]} > 0)) || fail 'AETHER_ABIS must list at least one ABI.'
for abi in "${requested_abis[@]}"; do
    case "$abi" in
        armeabi-v7a|arm64-v8a|x86_64) ;;
        *) fail "unsupported ABI '$abi'; supported: $DEFAULT_ABIS" ;;
    esac
done

if [[ -n "${ANDROID_NDK_HOME:-}" ]]; then
    [[ -d "$ANDROID_NDK_HOME" ]] || fail "ANDROID_NDK_HOME is not a directory: $ANDROID_NDK_HOME"
elif [[ -n "${ANDROID_NDK_ROOT:-}" ]]; then
    [[ -d "$ANDROID_NDK_ROOT" ]] || fail "ANDROID_NDK_ROOT is not a directory: $ANDROID_NDK_ROOT"
elif [[ -z "${ANDROID_HOME:-}${ANDROID_SDK_ROOT:-}" ]]; then
    fail 'Set ANDROID_NDK_HOME or ANDROID_HOME/ANDROID_SDK_ROOT so cargo-ndk can find the Android NDK.'
fi

mkdir -p "$(dirname "$SOURCE_DIR")" "$(dirname "$OUTPUT_DIR")"
if [[ -d "$SOURCE_DIR/.git" ]]; then
    current_url="$(git -C "$SOURCE_DIR" remote get-url origin 2>/dev/null || true)"
    [[ "$current_url" == "$UPSTREAM_URL" ]] || fail "existing source checkout has unexpected origin: $current_url"
else
    [[ ! -e "$SOURCE_DIR" ]] || fail "source path exists but is not a git checkout: $SOURCE_DIR"
    git clone --filter=blob:none --no-checkout --depth 1 "$UPSTREAM_URL" "$SOURCE_DIR"
    git -C "$SOURCE_DIR" sparse-checkout init --cone
    git -C "$SOURCE_DIR" sparse-checkout set native/android-bridge native/aether native/third-party/boring-sys-5.3
fi

git -C "$SOURCE_DIR" fetch --depth 1 origin "$UPSTREAM_REV"
git -C "$SOURCE_DIR" checkout --detach FETCH_HEAD >/dev/null
actual_rev="$(git -C "$SOURCE_DIR" rev-parse HEAD)"
[[ "$actual_rev" == "$UPSTREAM_REV" ]] || fail "source revision mismatch: expected $UPSTREAM_REV, got $actual_rev"

MANIFEST="$SOURCE_DIR/native/android-bridge/Cargo.toml"
[[ -f "$MANIFEST" ]] || fail "pinned JNI manifest missing: $MANIFEST"
cd "$SOURCE_DIR/native/android-bridge"
active_toolchain="$(rustup show active-toolchain 2>/dev/null || true)"
[[ "$active_toolchain" == 1.98.0* ]] ||
    fail 'The pinned native workspace requires Rust toolchain 1.98.0.'

# The upstream toolchain manifest pins armv7, arm64, and x86_64; x86 is not
# included in that pinned target list and is deliberately rejected above.
for abi in "${requested_abis[@]}"; do
    case "$abi" in
        armeabi-v7a) target=armv7-linux-androideabi ;;
        arm64-v8a) target=aarch64-linux-android ;;
        x86_64) target=x86_64-linux-android ;;
    esac
    rustup target add --toolchain 1.98.0 "$target"
done

rm -rf "$OUTPUT_DIR"
mkdir -p "$OUTPUT_DIR"
cd "$SOURCE_DIR/native/android-bridge"
for abi in "${requested_abis[@]}"; do
    printf 'Building WhiteAestherMobile %s for %s\n' "$UPSTREAM_REV" "$abi"
    cargo ndk -t "$abi" -o "$OUTPUT_DIR" build --release --locked
    [[ -s "$OUTPUT_DIR/$abi/libwhiteaesther_core.so" ]] ||
        fail "cargo-ndk did not produce $OUTPUT_DIR/$abi/libwhiteaesther_core.so"
done

printf 'Aether JNI artifacts built (not activated):\n'
for abi in "${requested_abis[@]}"; do
    printf '  %s  %s\n' "$abi" "$OUTPUT_DIR/$abi/libwhiteaesther_core.so"
done
