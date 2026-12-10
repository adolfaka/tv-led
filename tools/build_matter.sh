#!/bin/bash
# Builds the Matter SDK's Android controller for 32- and 64-bit ARM and puts it in app/matter:
# its jars, and the native libraries (stripped) in app/matter/jni/armeabi-v7a and app/matter/jni/arm64-v8a.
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
OUT=out/tvled-arm # the jars are the same in both builds: they come from this one
JARS="src/controller/java/CHIPController.jar src/controller/java/CHIPClusters.jar src/controller/java/CHIPClusterID.jar
      src/controller/java/CHIPInteractionModel.jar src/controller/java/OnboardingPayload.jar
      src/controller/java/libMatterTlv.jar src/controller/java/libMatterJson.jar src/platform/android/AndroidPlatform.jar"

cd "$SDK"
set +u; source scripts/activate.sh >/dev/null; set -u
third_party/java_deps/set_up_java_deps.sh || true
# Only what TV LED takes: the whole tree also builds the SDK's examples, and for arm64 the NDK's clang never
# finishes one of them (tv-casting-common's DataModelLogger.cpp: over an hour, 40 s for arm).
for abi in armeabi-v7a:arm arm64-v8a:arm64; do
  out=out/tvled-${abi##*:}
  gn gen "$out" --args="target_os=\"android\" target_cpu=\"${abi##*:}\" android_ndk_root=\"$NDK\" \
    android_sdk_root=\"$ANDROID_HOME\" is_debug=false chip_build_controller_dynamic_server=false"
  targets="lib/jni/${abi%%:*}/libCHIPController.so lib/jni/${abi%%:*}/libc++_shared.so"
  [ "$out" = "$OUT" ] && for jar in $JARS; do targets="$targets lib/$jar"; done
  ninja -C "$out" $targets
done

rm -rf "$APP/matter"; mkdir -p "$APP/matter/jni"
for jar in $JARS; do
  cp "$OUT/lib/$jar" "$APP/matter/"
done
STRIP=$(ls "$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip | head -1)
for abi in armeabi-v7a:arm arm64-v8a:arm64; do
  mkdir -p "$APP/matter/jni/${abi%%:*}"
  for so in libCHIPController.so libc++_shared.so; do
    "$STRIP" --strip-unneeded -o "$APP/matter/jni/${abi%%:*}/$so" "out/tvled-${abi##*:}/lib/jni/${abi%%:*}/$so"
  done
done
echo "Matter SDK $(git describe --tags --always) → $APP/matter"
ls -la "$APP/matter" "$APP/matter/jni/"*
