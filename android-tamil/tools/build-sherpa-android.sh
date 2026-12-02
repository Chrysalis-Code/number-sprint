#!/usr/bin/env bash
# Builds the sherpa-onnx JNI library for Android (arm64-v8a, armeabi-v7a) from source and copies it,
# with ONNX Runtime, into app/src/main/jniLibs. Nothing comes from GitHub release pages: sherpa-onnx and
# its dependencies are git clones (FETCHCONTENT_SOURCE_DIR_*), ONNX Runtime is Microsoft's Maven Central AAR.
# Needs: ANDROID_HOME (with cmdline-tools), git, curl, unzip, make.
# The Kotlin API in app/src/main/java/com/k2fsa/sherpa/onnx is from the same sherpa-onnx commit.
set -euo pipefail
APP=$(cd "$(dirname "$0")/.." && pwd)
SHERPA_COMMIT=97b519a
B=${BUILD_DIR:-$APP/build/sherpa}
SRC=$B/sherpa-onnx
DEPS=$B/deps
mkdir -p $DEPS
: "${ANDROID_HOME:?set ANDROID_HOME}"
if [ ! -d $SRC/.git ]; then
  git clone -q https://github.com/k2-fsa/sherpa-onnx $SRC
  git -C $SRC checkout -q $SHERPA_COMMIT
fi

echo "== NDK + cmake"
NDK_VER=27.2.12479018
[ -d $ANDROID_HOME/ndk/$NDK_VER ] || (yes || true) | $ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager "ndk;$NDK_VER" "cmake;3.31.6" > $B/sdk.log 2>&1
NDK=$ANDROID_HOME/ndk/$NDK_VER
CMAKE=$ANDROID_HOME/cmake/3.31.6/bin/cmake
ls $NDK/build/cmake/android.toolchain.cmake $CMAKE

echo "== ONNX Runtime (Maven Central)"
ORT=$B/ort-1.28.0
if [ ! -d $ORT/jni ]; then
  mkdir -p $ORT
  curl -fsSL -o $B/ort.aar https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.28.0/onnxruntime-android-1.28.0.aar
  (cd $ORT && unzip -q $B/ort.aar)
fi
ls $ORT/jni $ORT/headers | head

echo "== dependencies (git clones at pinned versions)"
clone() { # dir url ref
  [ -d $DEPS/$1/.git ] || git clone -q --depth 1 --branch "$3" "$2" $DEPS/$1 2>/dev/null || {
    rm -rf $DEPS/$1; git clone -q "$2" $DEPS/$1 && git -C $DEPS/$1 checkout -q "$3"; }
}
clone kaldi_native_fbank https://github.com/csukuangfj/kaldi-native-fbank v1.23.3
clone kaldi_native_io https://github.com/csukuangfj/kaldi_native_io v1.23.2
clone kissfft https://github.com/mborgerding/kissfft febd4caeed32e33ad8b2e0bb5ea77542c40f18ec
clone openfst https://github.com/csukuangfj/openfst v1.8.5-2026-11-21
clone utf8proc https://github.com/JuliaStrings/utf8proc v2.12.0
clone kaldifst https://github.com/k2-fsa/kaldifst v1.9.2
clone kaldi_decoder https://github.com/k2-fsa/kaldi-decoder v0.6.0
clone kaldi_hmm_gmm https://github.com/csukuangfj/kaldi-hmm-gmm v1.3.6
clone simple-sentencepiece https://github.com/pkufool/simple-sentencepiece v0.7
clone json https://github.com/nlohmann/json v3.12.0
clone hclust_cpp https://github.com/csukuangfj/hclust-cpp 2026-02-25
clone eigen https://gitlab.com/libeigen/eigen.git 5.0.1
ls $DEPS

FC=""
for d in $DEPS/*; do
  n=$(basename $d | tr 'a-z' 'A-Z')
  FC="$FC -DFETCHCONTENT_SOURCE_DIR_$n=$d"
done

for ABI in ${ABIS:-arm64-v8a armeabi-v7a}; do
  echo "== build $ABI"
  O=$B/build-$ABI
  mkdir -p $O && cd $O
  export SHERPA_ONNXRUNTIME_LIB_DIR=$ORT/jni/$ABI/
  export SHERPA_ONNXRUNTIME_INCLUDE_DIR=$ORT/headers/
  $CMAKE -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
    -DFETCHCONTENT_FULLY_DISCONNECTED=ON $FC \
    -DSHERPA_ONNX_ENABLE_TTS=ON -DSHERPA_ONNX_ENABLE_SPEAKER_DIARIZATION=OFF \
    -DSHERPA_ONNX_ENABLE_BINARY=OFF -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON \
    -DSHERPA_ONNX_ENABLE_PYTHON=OFF -DSHERPA_ONNX_ENABLE_TESTS=OFF -DSHERPA_ONNX_ENABLE_CHECK=OFF \
    -DSHERPA_ONNX_ENABLE_PORTAUDIO=OFF -DSHERPA_ONNX_ENABLE_WEBSOCKET=OFF -DSHERPA_ONNX_ENABLE_JNI=ON \
    -DSHERPA_ONNX_LINK_LIBSTDCPP_STATICALLY=OFF -DSHERPA_ONNX_ENABLE_C_API=OFF \
    -DSHERPA_ONNX_ENABLE_RKNN=OFF -DSHERPA_ONNX_ENABLE_QNN=OFF \
    -DCMAKE_INSTALL_PREFIX=./install -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-21 \
    $( [ $ABI = armeabi-v7a ] && echo -DANDROID_ARM_NEON=ON ) \
    $SRC > cmake.log 2>&1 || { tail -40 cmake.log; exit 1; }
  make -j4 > make.log 2>&1 || { grep -m5 -B2 -A8 'error' make.log; tail -20 make.log; exit 1; }
  make install/strip > install.log 2>&1
  ls -la install/lib
  mkdir -p $APP/app/src/main/jniLibs/$ABI
  cp install/lib/libsherpa-onnx-jni.so install/lib/libonnxruntime.so $APP/app/src/main/jniLibs/$ABI/
done
echo BUILD-DONE
