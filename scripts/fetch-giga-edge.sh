#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export ANDROID_NDK_ROOT="$ANDROID_HOME/ndk/28.0.13004108" GIT_TERMINAL_PROMPT=0
SDK_SRC="$(cd "${1:?GigaEdge SDK checkout}" && pwd)"
MODELS="$(cd "${2:?GigaEdge Models checkout}" && pwd)"
sdk_rev=9186e92d75435e10928556af86594e9a1ace2bd0
[[ "$(git -C "$SDK_SRC" rev-parse HEAD)" = "$sdk_rev" ]] || { echo "Expected SDK $sdk_rev" >&2; exit 1; }
[[ -d "$ANDROID_NDK_ROOT" && "$(uname -s)" = Darwin ]] || { echo 'Need macOS and NDK 28.0.13004108' >&2; exit 1; }
command -v uv git curl unzip rg shasum >/dev/null
mkdir -p "$root/build/edge" "$root/app/libs/edge"
cd "$root/build/edge"
[[ -d venv ]] || uv venv --seed --python 3.12 venv
uv pip install --python venv/bin/python cmake==3.31.6 ninja==1.13.2
export PATH="$PWD/venv/bin:$PATH" DOWNLOAD_DIRECTORY="$PWD/sdk/downloads"
mkdir -p sdk/downloads dep/ci/scripts sdk-src ninja
git -C "$SDK_SRC" archive "$sdk_rev" | tar -xf - -C sdk-src
cp sdk-src/tools/oss_export/overlay/ci/scripts/{download_dependencies,net_retry}.sh dep/ci/scripts/
cp -R sdk-src/ci/dependencies dep/ci/
cp -R sdk-src/tools/oss_export/overlay/ci/dependencies/patches-oss dep/ci/dependencies/
if [[ ! -d "$DOWNLOAD_DIRECTORY/monocypher" ]]; then
    git clone --quiet --depth 1 --branch 4.0.2 https://github.com/LoupVaillant/Monocypher.git "$DOWNLOAD_DIRECTORY/monocypher"
fi
[[ "$(git -C "$DOWNLOAD_DIRECTORY/monocypher" rev-parse HEAD)" = 0d85f98c9d9b0227e42cf795cb527dff372b40a4 ]]
bash dep/ci/scripts/download_dependencies.sh --sdk-deps "jsoncpp audiofile kissfft libarchive yaml-cpp eigen openfst"
cmake -S "$SDK_SRC/ci/dependencies" -B sdk/dependencies \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_INSTALL_PREFIX="$PWD/sdk/install" \
    -DDEPS_SOURCE_DIR="$DOWNLOAD_DIRECTORY" \
    -DTARGET_OS=android_arm64 \
    -DBUILD_TFLITE=OFF \
    -DBUILD_ONNXRUNTIME=OFF \
    -DBUILD_LLAMA_CPP=OFF \
    -DBUILD_CURL=OFF \
    -DBUILD_COMMON_DEPS=ON '-DSDK_DEPS=jsoncpp;audiofile;monocypher;kissfft;eigen;libarchive;yaml-cpp;openfst' \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-29 \
    -DANDROID_STL=c++_static
cmake --build sdk/dependencies -- -j8
git init -q mp11
git -C mp11 fetch -q --depth 1 https://github.com/boostorg/mp11.git 0a0b5fb001ce0233ae3a6f99d849c0649e5a7361
git -C mp11 archive FETCH_HEAD include | tar xf - -C sdk/install

download() {
    if ! echo "$2  $1" | shasum -a 256 -c --status 2>/dev/null; then
        curl -fsSL --retry 3 "$3" -o "$1"
        echo "$2  $1" | shasum -a 256 -c
    fi
}
download ort.zip 01518867f78241138b6aa25925802e843a4fa9085af8d303d49e35bbb52aff4d \
    https://github.com/csukuangfj/onnxruntime-libs/releases/download/v1.28.2/onnxruntime-android-1.28.2.zip
unzip -qo ort.zip -d ort
mkdir -p sdk/install/{include/onnxruntime,lib/cmake/{boost_mp11,onnxruntime}}
cp -R ort/headers/. sdk/install/include/onnxruntime
cp ort/jni/arm64-v8a/libonnxruntime.so sdk/install/lib/
cat > sdk/install/lib/cmake/boost_mp11/boost_mp11-config.cmake <<'CMAKE'
add_library(Boost::mp11 INTERFACE IMPORTED GLOBAL)
set_target_properties(Boost::mp11 PROPERTIES INTERFACE_INCLUDE_DIRECTORIES "${CMAKE_CURRENT_LIST_DIR}/../../../include")
CMAKE
cat > sdk/install/lib/cmake/onnxruntime/onnxruntimeConfig.cmake <<'CMAKE'
add_library(onnxruntime::onnxruntime SHARED IMPORTED)
set_target_properties(onnxruntime::onnxruntime PROPERTIES IMPORTED_LOCATION "${CMAKE_CURRENT_LIST_DIR}/../../libonnxruntime.so" INTERFACE_INCLUDE_DIRECTORIES "${CMAKE_CURRENT_LIST_DIR}/../../../include;${CMAKE_CURRENT_LIST_DIR}/../../../include/onnxruntime")
CMAKE
for folder in dependencies downloads install; do
    [[ -L "ninja/$folder" ]] || ln -s "$PWD/sdk/$folder" "ninja/$folder"
done
sed -i '' '/^    src\/weights_key.cpp$/d' sdk-src/giga_edge/modules/model/CMakeLists.txt
sed -i '' '/# GIGA_EDGE_PRIVATE_BEGIN/,/# GIGA_EDGE_PRIVATE_END/d' sdk-src/giga_edge/lib/data_reader/CMakeLists.txt
sed -i '' -e '/release_salt.h/d' -e '/  const uint64_t salt = layout.release_id/,/^  }$/d' sdk-src/clients/bsp/src/engine.cpp
sed 's/^    meeting$/    meeting\
    fst\
    quick_commands/' sdk-src/cmake/presets/speech.cmake > sdk-src/cmake/presets/omalauncher.cmake
sed -i '' 's/Java_ai_gigaedge_\*;/Java_ai_gigaedge_*; Java_dev_omalauncher_voice_EdgeNative_match;/' sdk-src/clients/bsp/exported_symbols.map
(echo; cat ../../scripts/edge-fst.cpp) >> sdk-src/giga_edge/modules/fst/src/fst_rule/fst_rule.cpp
(
    cd "$PWD/sdk-src"
    export CMAKE_GENERATOR=Ninja
    export CXXFLAGS="-DGIGA_EDGE_OSS"
    bash ci/scripts/build_giga_edge.sh --target-os android_arm64 --preset omalauncher --build-onnxruntime --ndk-root "$ANDROID_NDK_ROOT" --android-api 29 --build-dir "$PWD/../ninja" --skip-tests --build-giga-edge-only --jobs 9
)
cp -R sdk-src/clients/bsp/kotlin/. bsp/
download enhance.zip 4a47d62193731b300549772b701145abe1978cc73a5d0ae6a3138b73fe7ecf35 \
    https://github.com/salute-developers/giga-edge-enhance/releases/download/v1.0.0/gigaedge-enhance-android-v1.0.0.zip
unzip -qo enhance.zip gigaedge-enhance-{sdk,model-quality48}-release.aar -d "$root/app/libs/edge"
mkdir -p native/arm64-v8a
tools="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/darwin-x86_64"
cp ninja/giga_edge/clients/bsp/libgiga_edge.so native/arm64-v8a/
cp "$tools/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" native/arm64-v8a/
"$tools/bin/llvm-strip" --strip-unneeded native/arm64-v8a/*.so
"$tools/bin/llvm-readelf" -d native/arm64-v8a/libgiga_edge.so | rg 'NEEDED|SONAME' | head -15
"$tools/bin/llvm-readelf" -l native/arm64-v8a/libgiga_edge.so | rg ' LOAD ' | head -6
(cd bsp && bash gradlew :giga-edge:assembleRelease -PgigaEdgeAndroidLibs="$PWD/../native" > ../aar3.log 2>&1) || { tail -18 aar3.log; exit 1; }
cp bsp/library/build/outputs/aar/giga-edge-release.aar ../../app/libs/edge/
for f in ../../app/libs/edge/*.aar; do shasum -a 256 "$f" | cut -d' ' -f1 >"$f.sha256"; done
unzip -l ../../app/libs/edge/giga-edge-release.aar | rg 'so$' | head -6
python "$root/scripts/edge-models.py" "$MODELS" "${3:-}"
