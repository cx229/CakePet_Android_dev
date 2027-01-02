#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [[ ! -d "$ndk/toolchains" ]]; then
  ndk=$(find "${ANDROID_HOME:-$ANDROID_SDK_ROOT}/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V |tail -1)
fi
export PATH="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH"
test -x "$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/clang"
abi="${1:-arm64-v8a}"
case "$abi" in
  arm64-v8a) rid=linux-bionic-arm64 ;;
  x86_64) rid=linux-bionic-x64 ;;
  *) echo "Unsupported CakeRig ABI: $abi" >&2; exit 1 ;;
esac
dotnet publish CakeRig.csproj -c Release -r "$rid" -p:PublishAot=true \
  -p:PublishAotUsingRuntimePack=true -p:DisableUnsupportedError=true -p:NativeLib=Shared
file="bin/Release/net10.0/$rid/publish/CakeRig.so"
llvm-readelf --dyn-syms -W "$file" | grep Java_com_cx_cakepet_RigNative_execute
mkdir -p "../app/build/rig/$abi"
cp "$file" "../app/build/rig/$abi/libCakeRig.so"
