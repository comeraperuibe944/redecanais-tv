#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOOLCHAIN_DIR="${HOME}/.local/android-toolchain"
JAVA_HOME="${JAVA_HOME:-${TOOLCHAIN_DIR}/jdk17}"
ANDROID_SDK="${ANDROID_SDK:-${TOOLCHAIN_DIR}/android-sdk}"
BUILD_TOOLS="${ANDROID_SDK}/build-tools/34.0.0"
PLATFORM_JAR="${ANDROID_SDK}/platforms/android-34/android.jar"

AAPT2="${BUILD_TOOLS}/aapt2"
D8="${BUILD_TOOLS}/d8"
ZIPALIGN="${BUILD_TOOLS}/zipalign"
APKSIGNER="${BUILD_TOOLS}/apksigner"
JAVAC="${JAVA_HOME}/bin/javac"
KEYTOOL="${JAVA_HOME}/bin/keytool"

export JAVA_HOME
export PATH="${JAVA_HOME}/bin:${PATH}"

BUILD_DIR="${PROJECT_DIR}/build"
rm -rf "${BUILD_DIR}"
mkdir -p "${BUILD_DIR}/compiled_res" "${BUILD_DIR}/gen" "${BUILD_DIR}/classes" "${BUILD_DIR}/dex"

echo "==> 1. Compilando recursos (aapt2 compile)..."
"${AAPT2}" compile --dir "${PROJECT_DIR}/res" -o "${BUILD_DIR}/compiled_res/resources.zip"

echo "==> 2. Linkando recursos e Manifest (aapt2 link)..."
"${AAPT2}" link \
  -o "${BUILD_DIR}/unaligned.apk" \
  -I "${PLATFORM_JAR}" \
  --manifest "${PROJECT_DIR}/AndroidManifest.xml" \
  --java "${BUILD_DIR}/gen" \
  --min-sdk-version 21 \
  --target-sdk-version 34 \
  -R "${BUILD_DIR}/compiled_res/resources.zip" \
  --auto-add-overlay

echo "==> 3. Compilando código Java (javac)..."
JAVA_FILES=()
while IFS= read -r -d '' f; do
  JAVA_FILES+=("$f")
done < <(find "${PROJECT_DIR}/src" "${BUILD_DIR}/gen" -name "*.java" -print0)

"${JAVAC}" \
  -source 1.8 -target 1.8 \
  -bootclasspath "${PLATFORM_JAR}" \
  -classpath "${PLATFORM_JAR}" \
  -d "${BUILD_DIR}/classes" \
  "${JAVA_FILES[@]}"

echo "==> 4. Gerando bytecode Android DEX (d8)..."
CLASS_FILES=()
while IFS= read -r -d '' f; do
  CLASS_FILES+=("$f")
done < <(find "${BUILD_DIR}/classes" -name "*.class" -print0)

"${D8}" \
  --release \
  --min-api 21 \
  --lib "${PLATFORM_JAR}" \
  --output "${BUILD_DIR}/dex" \
  "${CLASS_FILES[@]}"

echo "==> 5. Empacotando classes.dex no APK..."
python3 - "${BUILD_DIR}/unaligned.apk" "${BUILD_DIR}/dex/classes.dex" <<'PY'
import sys, zipfile
apk_path, dex_path = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk_path, "a", compression=zipfile.ZIP_DEFLATED) as zf:
    zf.write(dex_path, "classes.dex")
PY

echo "==> 6. Alinhando APK (zipalign)..."
"${ZIPALIGN}" -f -p 4 "${BUILD_DIR}/unaligned.apk" "${BUILD_DIR}/aligned.apk"

KEYSTORE="${PROJECT_DIR}/redecanais.keystore"
if [ ! -f "${KEYSTORE}" ]; then
  echo "==> Gerando chave de assinatura (${KEYSTORE})..."
  "${KEYTOOL}" -genkeypair -v \
    -keystore "${KEYSTORE}" \
    -alias redecanais \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -storepass redecanais123 \
    -keypass redecanais123 \
    -dname "CN=RedeCanais, OU=App, O=RedeCanais, L=SP, ST=SP, C=BR"
fi

OUT_APK="${PROJECT_DIR}/redecanais.apk"
echo "==> 7. Assinando APK (apksigner v1+v2+v3)..."
"${APKSIGNER}" sign \
  --ks "${KEYSTORE}" \
  --ks-key-alias redecanais \
  --ks-pass pass:redecanais123 \
  --key-pass pass:redecanais123 \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "${OUT_APK}" \
  "${BUILD_DIR}/aligned.apk"

echo "==> 8. Verificando assinatura e metadados do APK..."
"${APKSIGNER}" verify --verbose "${OUT_APK}"
"${AAPT2}" dump badging "${OUT_APK}" | head -n 30

ls -lh "${OUT_APK}"
echo "==> APK pronto em: ${OUT_APK}"
