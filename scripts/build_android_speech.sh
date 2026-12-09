#!/bin/bash
# Build the isolated on-device speech runtime (pinned anomalyco/transcribe.cpp + private ggml)
# and its JNI bridge for Android arm64-v8a. Output: $WORK/jniLibs, for -Pquenderin.speechLibDir.
# Mirrors scripts/build_android_diffusion.sh: fetch only the pinned source, never model weights.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd -P)"
: "${1:?New absolute work directory required}"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the established NDK}"
WORK="$1"
JOBS="${QUENDERIN_SPEECH_BUILD_JOBS:-3}"
case "$WORK" in /*) ;; *) echo "Absolute work path required" >&2; exit 1 ;; esac
case "$JOBS" in ''|0*|*[!0-9]*) echo "QUENDERIN_SPEECH_BUILD_JOBS must be a positive integer" >&2; exit 1 ;; esac
test ! -e "$WORK" && test ! -L "$WORK" || { echo "Existing build path is preserved" >&2; exit 1; }
mkdir -p "$WORK"
python3 "$ROOT/scripts/prepare_speech_runtime.py" fetch --destination "$WORK/transcribe"
# OpenMP, dynamic backends and host-native tuning stay off: the runtime must depend only on
# Android system libraries (c++_static), exactly like the desktop worker build flags.
cmake -S "$ROOT/native/speech" -B "$WORK/build" \
  -DTRANSCRIBE_SOURCE="$WORK/transcribe" -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static \
  -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=OFF -DTRANSCRIBE_USE_OPENMP=OFF -DGGML_OPENMP=OFF \
  -DTRANSCRIBE_GGML_BACKEND_DL=OFF -DGGML_BACKEND_DL=OFF -DTRANSCRIBE_VULKAN=OFF \
  -DQUENDERIN_SPEECH_BUILD_CLI=OFF \
  -DPython3_EXECUTABLE="$(command -v python3)"
cmake --build "$WORK/build" --target quenderin_speech quenderin_speech_jni --parallel "$JOBS"
# Seal the final stripped bytes; AGP preserves these two already-stripped DSOs (keepDebugSymbols).
STRIP_TOOLS=( "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-strip )
test "${#STRIP_TOOLS[@]}" -eq 1 && test -x "${STRIP_TOOLS[0]}" || { echo "Exact NDK strip tool required" >&2; exit 1; }
"${STRIP_TOOLS[0]}" --strip-unneeded "$WORK/build/bin/libquenderin_speech.so" "$WORK/build/bin/libquenderin_speech_jni.so"
python3 "$ROOT/scripts/prepare_speech_runtime.py" verify-library \
  --library "$WORK/build/bin/libquenderin_speech.so" --platform elf
mkdir -p "$WORK/jniLibs/arm64-v8a"
cp "$WORK/build/bin/libquenderin_speech.so" "$WORK/build/bin/libquenderin_speech_jni.so" "$WORK/jniLibs/arm64-v8a/"
python3 - "$WORK/jniLibs" "$ROOT" <<'PY'
import hashlib,json,pathlib,sys
p,root=map(pathlib.Path,sys.argv[1:])
lock=json.loads((root/'shared/speech-runtime.json').read_text())
stamp={'version':1,'revision':lock['revision'],'abiVersion':lock['abiVersion'],
       'hexRevision':lock['hex']['revision'],'androidStl':'c++_static',
       'files':{f.name:hashlib.sha256(f.read_bytes()).hexdigest() for f in sorted((p/'arm64-v8a').glob('*.so'))}}
(p/'quenderin-speech-runtime.json').write_text(json.dumps(stamp,indent=2)+'\n')
PY
python3 "$ROOT/scripts/verify_speech_android_package.py" --libraries "$WORK/jniLibs"
