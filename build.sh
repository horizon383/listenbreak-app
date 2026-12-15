#!/bin/bash
# 手工构建「听歇」APK：javac + d8 + aapt2 + zipalign + apksigner
#   用法：./build.sh                  按 AndroidManifest.xml 里的版本构建
#         ./build.sh 0.3 4            改版本名/版本号后构建
#         ./build.sh --test           只跑纯逻辑单测
#   依赖：JDK、Python 3、Android SDK（platform android-34 与较新的 build-tools）。
#   可用环境变量覆盖：ANDROID_HOME、PLATFORM_JAR、RESOURCE_JAR、AAPT2、
#   ZIPALIGN、APKSIGNER、D8、KEYSTORE、KEY_ALIAS、KEYSTORE_PASS、KEY_PASS。
set -e
P="$(cd "$(dirname "$0")" && pwd)"
cd "$P"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
if [ ! -d "$SDK" ]; then
    echo "找不到 Android SDK：请设置 ANDROID_HOME 或 ANDROID_SDK_ROOT" >&2
    exit 1
fi

first_existing() {
    for f in "$@"; do
        if [ -f "$f" ]; then
            printf '%s\n' "$f"
            return 0
        fi
    done
    return 1
}

# 编译用较新的 android.jar；aapt2 优先用 android-34 的资源表。
AJ="${PLATFORM_JAR:-}"
if [ -z "$AJ" ]; then
    AJ="$(first_existing \
        "$SDK"/platforms/android-36/android.jar \
        "$SDK"/platforms/android-35/android.jar \
        "$SDK"/platforms/android-34/android.jar || true)"
fi
if [ -z "$AJ" ] || [ ! -f "$AJ" ]; then
    echo "找不到 Android platform（至少需要 android-34 的 android.jar）" >&2
    exit 1
fi
AJR="${RESOURCE_JAR:-}"
if [ -z "$AJR" ]; then
    if [ -f "$SDK/platforms/android-34/android.jar" ]; then
        AJR="$SDK/platforms/android-34/android.jar"
    else
        AJR="$AJ"
    fi
fi
if [ ! -f "$AJR" ]; then
    echo "找不到 aapt2 用的 android.jar：$AJR" >&2
    exit 1
fi

tool_probe() {
    case "$1" in
        aapt2|apksigner) "$2" version >/dev/null 2>&1 ;;
        zipalign) "$2" -h 2>&1 | grep -q "Zip alignment" ;;
        d8) "$2" --version >/dev/null 2>&1 ;;
        *) "$2" --help >/dev/null 2>&1 ;;
    esac
}

pick_tool() {
    local name="$1" env_name="$2" override c
    eval "override=\${$env_name:-}"
    if [ -n "$override" ]; then
        printf '%s\n' "$override"
        return 0
    fi
    local candidates=()
    while IFS= read -r c; do
        [ -n "$c" ] && candidates+=("$c")
    done < <(ls -d "$SDK"/build-tools/*/"$name" 2>/dev/null | sort -Vr || true)
    c="$(command -v "$name" 2>/dev/null || true)"
    [ -n "$c" ] && candidates+=("$c")
    for c in "${candidates[@]}"; do
        if [ -x "$c" ] && tool_probe "$name" "$c"; then
            printf '%s\n' "$c"
            return 0
        fi
    done
    return 1
}

AAPT2="$(pick_tool aapt2 AAPT2 || true)"
ZIPALIGN="$(pick_tool zipalign ZIPALIGN || true)"
APKSIGNER="$(pick_tool apksigner APKSIGNER || true)"
D8="$(pick_tool d8 D8 || true)"
for pair in "aapt2:$AAPT2" "zipalign:$ZIPALIGN" "apksigner:$APKSIGNER" "d8:$D8"; do
    name="${pair%%:*}"
    value="${pair#*:}"
    if [ -z "$value" ]; then
        echo "找不到可用的 $name：请安装 Android build-tools，或用环境变量指定" >&2
        exit 1
    fi
done

run_tests() {
    echo "== 单元测试 =="
    rm -rf build/test-classes
    mkdir -p build/test-classes
    javac -encoding UTF-8 -d build/test-classes \
        java/com/dsh/listenbreak/Logic.java \
        java/com/dsh/listenbreak/DoseModel.java \
        tests/CoreTest.java
    java -ea -cp build/test-classes com.dsh.listenbreak.CoreTest
}

if [ "$1" = "--test" ]; then
    run_tests
    exit 0
fi

if [ -n "$1" ]; then
    python3 - "$1" "${2:-}" <<'PY'
import re, sys
name, code = sys.argv[1], sys.argv[2]
p = 'AndroidManifest.xml'
s = open(p, encoding='utf-8').read()
s = re.sub(r'android:versionName="[^"]*"', 'android:versionName="%s"' % name, s)
if code:
    s = re.sub(r'android:versionCode="\d+"', 'android:versionCode="%s"' % code, s)
open(p, 'w', encoding='utf-8').write(s)
print("版本改为 %s (versionCode %s)" % (name, code or "不变"))
PY
fi

run_tests

rm -rf build/classes build/dex build/gen build/res.zip build/app-unsigned.apk \
       build/app-aligned.apk build/listenbreak.apk
mkdir -p build/classes build/dex build/gen

echo "== 1/6 编译资源"
$AAPT2 compile --dir res -o build/res.zip
$AAPT2 link -o build/app-unsigned.apk -I "$AJR" \
    --manifest AndroidManifest.xml --java build/gen \
    --min-sdk-version 26 --target-sdk-version 34 --auto-add-overlay -R build/res.zip

echo "== 2/6 编译 Java"
javac -encoding UTF-8 -source 8 -target 8 -classpath "$AJ" -d build/classes \
    $(find java build/gen -name '*.java')

echo "== 3/6 dex"
$D8 --lib "$AJ" --min-api 26 --output build/dex $(find build/classes -name '*.class')

echo "== 4/6 打包"
python3 - <<'PY'
import zipfile
z = zipfile.ZipFile('build/app-unsigned.apk', 'a', zipfile.ZIP_DEFLATED)
z.write('build/dex/classes.dex', 'classes.dex')
z.close()
PY
$ZIPALIGN -f 4 build/app-unsigned.apk build/app-aligned.apk

echo "== 5/6 签名"
KEYSTORE="${KEYSTORE:-debug.keystore}"
KEYSTORE_PASS="${KEYSTORE_PASS:-android}"
KEY_ALIAS="${KEY_ALIAS:-k}"
KEY_PASS="${KEY_PASS:-$KEYSTORE_PASS}"
[ -f "$KEYSTORE" ] || keytool -genkeypair -keystore "$KEYSTORE" -alias "$KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KEYSTORE_PASS" -keypass "$KEY_PASS" -dname "CN=ListenBreak" >/dev/null 2>&1
$APKSIGNER sign --ks "$KEYSTORE" --ks-pass "pass:$KEYSTORE_PASS" \
    --ks-key-alias "$KEY_ALIAS" --key-pass "pass:$KEY_PASS" \
    --out build/listenbreak.apk build/app-aligned.apk
$APKSIGNER verify build/listenbreak.apk >/dev/null
echo "签名校验通过"

echo "== 6/6 版本与摘要"
$AAPT2 dump badging build/listenbreak.apk | head -1
sha256sum build/listenbreak.apk | tee build/SHA256SUMS.txt
ls -l build/listenbreak.apk
echo "OK -> $P/build/listenbreak.apk"
