#!/bin/bash
# Builds the Matter SDK's Android controller for 32-bit ARM and puts it in app/matter:
# its jars, and the native libraries (stripped) in app/matter/jni/armeabi-v7a.
#
#   tools/build_matter.sh <path to connectedhomeip>
#
# The SDK: git clone --depth 1 --branch v1.6.1.0 https://github.com/project-chip/connectedhomeip
#          cd connectedhomeip && python3 scripts/checkout_submodules.py --shallow --platform android
#          source scripts/bootstrap.sh -p all,android
# Also needed: JDK 17, the Android SDK (ANDROID_HOME) with NDK 28.2.13676358, kotlinc 2.1.10 on PATH.
# Some of the SDK's Java deps are fetched from a host that refuses (third_party/java_deps): google-collect
# is only for its tests; any jar named google-collect-1.0-rc1.jar in third_party/java_deps/artifacts will do.
set -euo pipefail
SDK=$(cd "${1:?path to connectedhomeip}" && pwd)
APP=$(cd "$(dirname "$0")/../app" && pwd)
NDK=${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}
OUT=out/tvled-arm

cd "$SDK"
set +u; source scripts/activate.sh >/dev/null; set -u
third_party/java_deps/set_up_java_deps.sh || true
gn gen "$OUT" --args="target_os=\"android\" target_cpu=\"arm\" android_ndk_root=\"$NDK\" \
  android_sdk_root=\"$ANDROID_HOME\" is_debug=false chip_build_controller_dynamic_server=false"
ninja -C "$OUT"

rm -rf "$APP/matter"; mkdir -p "$APP/matter/jni/armeabi-v7a"
for jar in src/controller/java/{CHIPController,CHIPClusters,CHIPClusterID,CHIPInteractionModel,OnboardingPayload,libMatterTlv,libMatterJson}.jar \
           src/platform/android/AndroidPlatform.jar; do
  cp "$OUT/lib/$jar" "$APP/matter/"
done
STRIP=$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip | head -1)
for so in libCHIPController.so libc++_shared.so; do
  "$STRIP" --strip-unneeded -o "$APP/matter/jni/armeabi-v7a/$so" "$OUT/lib/jni/armeabi-v7a/$so"
done
echo "Matter SDK $(git describe --tags --always) → $APP/matter"
ls -la "$APP/matter" "$APP/matter/jni/armeabi-v7a"
