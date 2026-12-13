#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME}"
node --check android/preload.js
tools="$ANDROID_HOME/build-tools/36.0.0"
sdk="$ANDROID_HOME/platforms/android-36/android.jar"
out="$PWD/android/build"
cache="${BUN_ANDROID_CACHE:-$out/cache}"
abi="${ABI:-arm64-v8a}"
case "$abi" in
  arm64-v8a) arch=aarch64; sha=240c66304af1055cd372ecbc76c66d668b890f95a399c3cd178c4098373b696b ;;
  x86_64) arch=x64; sha=e0baec89fd0029fe52a6b8147d4d27956fc6cc4f0d9a66e2b6496635175a232c ;;
  *) exit 2 ;;
esac
mkdir -p "$cache/$arch" "$out"
archive="oven-bun-linux-$arch-android-1.4.4.tgz"
(
  cd "$cache/$arch"
  if [[ ! -f "$archive" ]]; then npm pack --ignore-scripts "@oven/bun-linux-$arch-android@1.4.4"; fi
  echo "$sha  $archive" | sha256sum -c -
)
bash android/build-git.sh "$abi"
if [[ "${SKIP_UI:-0}" != 1 ]]; then FLECTEN_ANDROID=1 bun run build:ui; fi
stage=$(mktemp -d "$out/stage.XXXXXXXX")
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage"/{res/drawable-nodpi,assets,classes,lib/"$abi"}
bun build --target=bun --minify android/agent.ts --outfile "$stage/agent.js"
cp -r ui/dist "$stage/assets/ui"
cp android/{preload.js,mobile.css} "$stage/assets/ui"
sed -i '/<title>/a\    <script src="./preload.js"></script>\n    <link rel="stylesheet" href="./mobile.css">' "$stage/assets/ui/index.html"
cp shell/agent-commands.json LICENSE THIRD_PARTY_NOTICES.md "$stage/assets/"
cp build/icon.png "$stage/res/drawable-nodpi/icon.png"
zip -q -r "$stage/assets/runtime.zip" prompts
zip -qj "$stage/assets/runtime.zip" "$stage/agent.js"
tar -xOf "$cache/$arch/$archive" package/bin/bun > "$stage/lib/$abi/libbun.so"
cp "$out/native/$abi/libgit.so" "$stage/lib/$abi/"
cp "$out/native/$abi/COPYING" "$stage/assets/GIT-LICENSE.txt"
javac --release 11 -encoding UTF-8 -classpath "$sdk" -d "$stage/classes" android/src/*.java
"$tools/d8" --min-api 29 --lib "$sdk" --output "$stage" "$stage"/classes/app/flecten/mobile/*.class
"$tools/aapt2" compile --dir "$stage/res" -o "$stage/resources.zip"
"$tools/aapt2" link -I "$sdk" -A "$stage/assets" --manifest android/AndroidManifest.xml -o "$stage/base.apk" "$stage/resources.zip"
cd "$stage"
zip -q -1 base.apk classes.dex "lib/$abi/libbun.so" "lib/$abi/libgit.so"
"$tools/zipalign" -f 4 base.apk aligned.apk
if [[ ! -f "$out/mobile.p12" ]]; then
  keytool -genkeypair -keystore "$out/mobile.p12" -storepass android -alias mobile -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Flecten Mobile Test"
fi
apk="$out/Flecten-$abi.apk"
"$tools/apksigner" sign --ks "$out/mobile.p12" --ks-pass pass:android --out "$apk" aligned.apk
"$tools/apksigner" verify --verbose "$apk"
ls -lh "$apk"
