#!/bin/bash
# Unsigned Android 0.6.4 AAB build from tag-source b77d4b55 (NO signing, NO upload). Stages are idempotent-ish; log to build.log
set -euo pipefail
W=/workspace/q064-android-build
SRC=$W/src
SDK=/home/box/Android/Sdk
log(){ echo "[$(date +%H:%M:%S)] $*"; }
cd $W
if [ ! -d $SRC/.git ] && [ ! -f $SRC/.git ]; then
  log "clone (shared objects, checkout b77d4b55)"; git clone --no-checkout --shared /workspace/quenderin-v063 $SRC; git -C $SRC checkout -q b77d4b555b4cceedce55dbd97b4ca5fa00eb2b05
fi
if [ ! -x $W/jdk/bin/java ]; then
  log "JDK 21 (Temurin)"; curl -fsSL -m 600 -o jdk.tgz "https://api.adoptium.net/v3/binary/latest/21/ga/linux/x64/jdk/hotspot/normal/eclipse"; mkdir -p jdk; tar -xzf jdk.tgz -C jdk --strip-components=1; rm -f jdk.tgz
fi
export JAVA_HOME=$W/jdk PATH=$W/jdk/bin:$PATH ANDROID_HOME=$SDK ANDROID_SDK_ROOT=$SDK
java -version 2>&1 | head -1
SM=$(ls $SDK/cmdline-tools/*/bin/sdkmanager | head -1)
log "sdkmanager packages"; (yes | $SM --sdk_root=$SDK "platforms;android-36" "build-tools;35.0.0" "ndk;26.3.11579264" "cmake;3.22.1" > $W/sdk.log 2>&1) || true; test -d $SDK/ndk/26.3.11579264 && test -d $SDK/platforms/android-36
export ANDROID_NDK_HOME=$SDK/ndk/26.3.11579264
export RUSTUP_HOME=$W/rustup CARGO_HOME=$W/cargo; export PATH=$CARGO_HOME/bin:$PATH
if [ ! -x $CARGO_HOME/bin/rustup ]; then log "install rustup"; curl -fsSL -m 300 https://sh.rustup.rs | sh -s -- -y --profile minimal --default-toolchain 1.90.0 --no-modify-path; fi
log "rust 1.90.0 + target"; rustup toolchain install 1.90.0 --profile minimal; rustup target add --toolchain 1.90.0 aarch64-linux-android
cd $SRC
log "Noise/JNA SDK"; timeout 1500 python3 -B native/remote-crypto/tools/native_sdk.py build --platform android --sdk $W/remote-android-sdk
log "Prism source"; python3 scripts/prepare_prism_runtime.py fetch --destination $W/prism-llama
log "diffusion runtime"; bash scripts/build_android_diffusion.sh $W/android-diffusion
log "gradle bundleRelease (unsigned)"
cd android
./gradlew :app:bundleRelease --no-daemon --console=plain -Pquenderin.runtime=prism -Pquenderin.llamaDir=$W/prism-llama -Pquenderin.diffusionLibDir=$W/android-diffusion/jniLibs -Pquenderin.remoteCryptoDir=$W/remote-android-sdk
cd $SRC
AAB=android/app/build/outputs/bundle/release/app-release.aab
python3 scripts/verify_diffusion_android_package.py --libraries $W/android-diffusion/jniLibs --package $AAB
timeout 300 python3 -B native/remote-crypto/tools/native_sdk.py verify-package --sdk $W/remote-android-sdk --package $AAB
cp $AAB $W/quenderin-android-0.6.4-9-b77d4b5-unsigned.aab; sha256sum $W/quenderin-android-0.6.4-9-b77d4b5-unsigned.aab | tee $W/quenderin-android-0.6.4-9-b77d4b5-unsigned.aab.sha256
log "DONE"
