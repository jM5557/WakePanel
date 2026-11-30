#!/usr/bin/env bash
# Build WakePanel on Arch Linux.
#   ./build.sh            -> builds WakePanel.apk
#   ./build.sh --install  -> also installs it on a USB/ADB-connected device
set -euo pipefail
cd "$(dirname "$(readlink -f "$0")")"

GRADLE_VERSION=8.7
CMDLINE_TOOLS=11076708          # Android command-line tools (needs JDK 17)
PLATFORM="platforms;android-34"
BUILD_TOOLS="build-tools;34.0.0"
SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
TOOLS_DIR="$PWD/.tools"

log() { printf '\n\033[1;34m==> %s\033[0m\n' "$*"; }

# 1. System packages --------------------------------------------------------
need=()
for p in jdk17-openjdk unzip curl; do
    pacman -Qq "$p" >/dev/null 2>&1 || need+=("$p")
done
if ((${#need[@]})); then
    log "Installing: ${need[*]}"
    sudo pacman -S --needed --noconfirm "${need[@]}"
fi
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
export PATH="$JAVA_HOME/bin:$PATH"

# 2. Android SDK -------------------------------------------------------------
SDKMANAGER="$SDK_DIR/cmdline-tools/latest/bin/sdkmanager"
if [[ ! -x "$SDKMANAGER" ]]; then
    log "Downloading Android command-line tools to $SDK_DIR"
    mkdir -p "$SDK_DIR/cmdline-tools" "$TOOLS_DIR"
    zip="$TOOLS_DIR/cmdline-tools.zip"
    curl -fL -o "$zip" "https://dl.google.com/android/repository/commandlinetools-linux-${CMDLINE_TOOLS}_latest.zip"
    rm -rf "$TOOLS_DIR/cmdline-tools" "$SDK_DIR/cmdline-tools/latest"
    unzip -q "$zip" -d "$TOOLS_DIR"
    mv "$TOOLS_DIR/cmdline-tools" "$SDK_DIR/cmdline-tools/latest"
    rm -f "$zip"
fi

log "Installing SDK packages (accepting licenses)"
set +o pipefail
yes | "$SDKMANAGER" --sdk_root="$SDK_DIR" --licenses >/dev/null
set -o pipefail
"$SDKMANAGER" --sdk_root="$SDK_DIR" "$PLATFORM" "$BUILD_TOOLS" "platform-tools" >/dev/null
echo "sdk.dir=$SDK_DIR" > local.properties

# 3. Gradle ------------------------------------------------------------------
GRADLE="$TOOLS_DIR/gradle-$GRADLE_VERSION/bin/gradle"
if [[ ! -x "$GRADLE" ]]; then
    log "Downloading Gradle $GRADLE_VERSION"
    mkdir -p "$TOOLS_DIR"
    curl -fL -o "$TOOLS_DIR/gradle.zip" "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"
    unzip -q -o "$TOOLS_DIR/gradle.zip" -d "$TOOLS_DIR"
    rm -f "$TOOLS_DIR/gradle.zip"
fi

# 4. Build -------------------------------------------------------------------
log "Building APK"
"$GRADLE" --no-daemon assembleRelease
cp app/build/outputs/apk/release/app-release.apk WakePanel.apk
log "Done: $PWD/WakePanel.apk"

# 5. Optional install ----------------------------------------------------------
if [[ "${1:-}" == "--install" ]]; then
    ADB="$SDK_DIR/platform-tools/adb"
    log "Installing via adb"
    "$ADB" devices
    "$ADB" install -r WakePanel.apk
fi
