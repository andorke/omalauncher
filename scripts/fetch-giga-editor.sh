#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="$(cd "${1:?GigaEdge SDK checkout}" && pwd)"
models="$(cd "${2:?GigaEdge Models checkout}" && pwd)"
[[ "$(git -C "$sdk" rev-parse HEAD)" == 9186e92d75435e10928556af86594e9a1ace2bd0 ]]
[[ "$(git -C "$models" rev-parse HEAD)" == fdcd38c2fced9721c421b4c3d84bef3326798ae8 ]]
ndk="${ANDROID_HOME:-$HOME/Library/Android/sdk}/ndk/28.0.13004108"
tools="$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin"
out="$root/app/libs/edge"
mkdir -p "$root/build/edge/editor" "$out/assets" "$out/native/arm64-v8a"
export PATH="$root/build/edge/venv/bin:$PATH"
cd "$root/build/edge/editor"
if [[ ! -f llama.tar.gz ]]; then
    curl -fsSL --retry 2 https://codeload.github.com/ggml-org/llama.cpp/tar.gz/d81235049384534c167caea52b85a694f6103d14 -o llama.tar.gz
fi
echo '6b58785f0a82898f4c3442417ff962e2d4b231b1bee5d033902ad90b27901e14  llama.tar.gz' | shasum -a 256 -c -
if [[ ! -f llama/.prepared ]]; then
    mkdir -p llama
    tar -xzf llama.tar.gz --strip-components=1 -C llama
    (cd llama && GIT_CEILING_DIRECTORIES="$(pwd -P | sed 's,/llama$,,')" git apply --no-index "$sdk"/tools/oss_export/overlay/ci/dependencies/patches-oss/llama.cpp/oss-*.patch)
    touch llama/.prepared
fi
cmake -S llama -B android -G Ninja -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_shared \
    -DCMAKE_BUILD_TYPE=Release -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_CPU_KLEIDIAI=OFF \
    -DGGML_CPU_ARM_ARCH=armv8-a -DBUILD_SHARED_LIBS=OFF -DLLAMA_BUILD_COMMON=OFF \
    -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_EXAMPLES=OFF
cmake --build android -j 8 --target llama
so="$out/native/arm64-v8a/liboma_editor.so"
"$tools/aarch64-linux-android29-clang++" -std=c++17 -O3 -fPIC -shared -fvisibility=hidden \
    -I llama/include -I llama/ggml/include "$root/scripts/edge-editor.cpp" \
    -Wl,--exclude-libs,ALL,-z,max-page-size=16384,-z,defs,-soname,liboma_editor.so \
    -Wl,--start-group android/src/libllama.a android/ggml/src/libggml*.a -Wl,--end-group \
    -llog -landroid -o "$so"
"$tools/llvm-strip" --strip-unneeded "$so"
"$tools/llvm-readelf" -d "$so" | rg 'NEEDED|SONAME'
"$tools/llvm-readelf" -l "$so" | rg ' LOAD '
shasum -a 256 "$so" | cut -d' ' -f1 > "$so.sha256"
cp llama/LICENSE "$out/assets/llama-license.txt"
python3 "$root/scripts/edge-models.py" "$models" --editor
