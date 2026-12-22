#!/bin/bash
set -eo pipefail
cd "$(dirname "$0")/.."
# Build manual tanpa Gradle. Toolchain lokal di .work/toolchain (JDK 17 + Android SDK 34),
# compiler Kotlin embeddable di .work/manual, AAR hev di third_party/.
export JAVA_HOME=$PWD/.work/toolchain/jdk
export PATH=$JAVA_HOME/bin:$PATH
SDK=$PWD/.work/toolchain/android-sdk
BT=$SDK/build-tools/34.0.0
AJAR=$SDK/platforms/android-34/android.jar
M=$PWD/.work/manual
HEV=$PWD/.work/hev
OUT=${1:-$PWD/erlandi-vpn-v1.0-beta.apk}
mkdir -p "$HEV"
if [ ! -f "$HEV/classes.jar" ]; then (cd "$HEV" && unzip -oq "$PWD/third_party/hev-socks5-tunnel/hev-socks5-tunnel.aar"); fi
rm -rf "$M/classes" "$M/dex" && mkdir -p "$M/classes" "$M/dex"
START=$(date +%s)
java -Xmx512m -XX:MaxMetaspaceSize=192m -cp "$M/kotlin-compiler-embeddable.jar:$M/kotlin-stdlib.jar:$M/trove4j.jar:$M/annotations.jar" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -cp "$AJAR:$M/kotlin-stdlib.jar:$HEV/classes.jar" -d "$M/classes" app/src/main/java/erlandi/vpn/*.kt
test -f "$M/classes/erlandi/vpn/MainActivity.class"
test -f "$M/classes/erlandi/vpn/SocksVpnService.class"
"$BT/aapt2" link -o "$M/unsigned.apk" -I "$AJAR" --manifest app/src/main/AndroidManifest.xml --min-sdk-version 26 --target-sdk-version 34
java -Xmx512m -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --lib "$AJAR" --min-api 26 --output "$M/dex" $(find "$M/classes" -name '*.class') "$M/kotlin-stdlib.jar" "$HEV/classes.jar"
cp "$M/unsigned.apk" "$M/withdex.apk"
(cd "$M/dex" && zip -q "$M/withdex.apk" classes.dex)
rm -rf "$M/native/lib" && mkdir -p "$M/native/lib"
for abi in arm64-v8a armeabi-v7a x86 x86_64; do mkdir -p "$M/native/lib/$abi"; cp "$HEV/jni/$abi/libhev-socks5-tunnel.so" "$M/native/lib/$abi/"; done
(cd "$M/native" && zip -q -r "$M/withdex.apk" lib)
"$BT/zipalign" -f 4 "$M/withdex.apk" "$M/aligned.apk"
"$BT/apksigner" sign --ks "$M/debug.keystore" --ks-pass pass:android --key-pass pass:android --out "$OUT" "$M/aligned.apk"
"$BT/apksigner" verify "$OUT" && echo SIGN_OK
"$BT/aapt" dump badging "$OUT" | head -3
unzip -l "$OUT" | grep -E 'classes.dex|libhev'
echo "BUILD_SECONDS=$(( $(date +%s)-START ))"
ls -la "$OUT"; sha256sum "$OUT"
