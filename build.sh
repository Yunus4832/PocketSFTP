#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
tools="$sdk/build-tools/${BUILD_TOOLS:-36.1.0}"
jar="$sdk/platforms/android-36/android.jar"
base="$PWD"
out="$PWD/build"
deps="${MINA_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/pocketsftp/mina}"
for tool in javac keytool curl sha256sum zip unzip "$tools"/{aapt2,d8,zipalign,apksigner}; do
    command -v "$tool" >/dev/null || { echo "缺少构建工具 $tool" >&2; exit 1; }
done
[[ -r "$jar" ]] || { echo "找不到 Android SDK $jar" >&2; exit 1; }
mkdir -p "$out" "$deps"
deps=$(cd "$deps" && pwd)
(
    cd "$deps"
    while read -r hash file; do
        lib=${file%-[0-9]*}
        version=${file#"$lib"-}
        case $lib in
            sshd-*) group=org/apache/sshd ;;
            slf4j-*) group=org/slf4j ;;
            bcprov-*) group=org/bouncycastle ;;
            *) exit 1 ;;
        esac
        if [[ ! -f "$file" ]]; then
            curl -fLsS --retry 2 "https://repo.maven.apache.org/maven2/$group/$lib/${version%.jar}/$file" -o "$file.part"
            echo "$hash  $file.part" | sha256sum -c - >/dev/null
            mv "$file.part" "$file"
        fi
    done < "$base/third_party/deps.sha256"
    sha256sum --quiet -c "$base/third_party/deps.sha256"
)
libs=()
while read -r hash file; do libs+=("$deps/$file"); done <third_party/deps.sha256
work=$(mktemp -d "$out/compile.XXXXXXXX")
trap 'find "$work" -depth -delete' EXIT
mkdir -p "$work/classes" "$work/assets/notices"
cp third_party/SLF4J-LICENSE.txt "$work/assets/notices/"
for file in "${libs[@]}"; do
    case "${file##*/}" in
        sshd-*)
            for notice in LICENSE NOTICE; do
                unzip -p "$file" "META-INF/$notice" > "$work/assets/notices/${file##*/}-$notice"
            done ;;
        bcprov-*) unzip -p "$file" META-INF/LICENSE.md > "$work/assets/notices/BC-LICENSE.md" ;;
    esac
done
"$tools/aapt2" compile --dir res -o "$work/res.zip"
"$tools/aapt2" link -I "$jar" -A "$work/assets" --manifest AndroidManifest.xml -o "$work/app.zip" "$work/res.zip"
javac --release 11 -encoding UTF-8 -cp "$jar:$(IFS=:; echo "${libs[*]}")" -d "$work/classes" \
    android/*.java
cd "$work"
"$tools/d8" --min-api 29 --lib "$jar" --output . classes/dev/yunus/pocket/*.class "${libs[@]}"
zip -q app.zip classes*.dex
"$tools/zipalign" -f 4 app.zip aligned.apk
if [[ ! -e "$out/debug.jks" ]]; then
    (umask 077; keytool -genkeypair -keystore "$out/debug.jks" -alias debug -storepass android \
        -keypass android -keyalg RSA -validity 3650 -dname CN=LocalDebug)
fi
"$tools/apksigner" sign --v4-signing-enabled false --ks "$out/debug.jks" --ks-pass pass:android --out "$work/PocketSFTP.apk" aligned.apk
"$tools/apksigner" verify "$work/PocketSFTP.apk"
mv "$work/PocketSFTP.apk" "$out/PocketSFTP.apk"
echo "$out/PocketSFTP.apk"
