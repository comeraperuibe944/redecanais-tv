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

OTA_ONLY=0
BUMP_DEX=0
BUMP_WEB=0
WITH_APK_HASH=0

for arg in "$@"; do
  case "$arg" in
    --ota-only) OTA_ONLY=1 ;;
    --bump-dex) BUMP_DEX=1 ;;
    --bump-web) BUMP_WEB=1 ;;
    --with-apk-hash) WITH_APK_HASH=1 ;;
    *)
      echo "Uso: $0 [--ota-only] [--bump-dex] [--bump-web] [--with-apk-hash]" >&2
      exit 1
      ;;
  esac
done

PRIV_PEM="${PROJECT_DIR}/ota_signing_private.pem"
PUB_B64_FILE="${PROJECT_DIR}/ota_signing_public.der.b64"
if [ ! -f "${PRIV_PEM}" ]; then
  echo "==> Gerando chave privada RSA-2048 OTA..."
  openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "${PRIV_PEM}"
  chmod 600 "${PRIV_PEM}"
fi
openssl pkey -in "${PRIV_PEM}" -pubout -outform DER | base64 -w0 > "${PUB_B64_FILE}"

python3 - "${PUB_B64_FILE}" "${PROJECT_DIR}/src_shell/bi/redecanais/app/OtaPublicKey.java" <<'PY'
import sys
b64 = open(sys.argv[1], "r", encoding="utf-8").read().strip()
chunks = [b64[i:i+64] for i in range(0, len(b64), 64)]
lines = ['package bi.redecanais.app;', '', 'public final class OtaPublicKey {', '    private OtaPublicKey() {}', '', '    public static final String RSA_PUBLIC_KEY_B64 =']
for idx, ch in enumerate(chunks):
    suffix = ';' if idx == len(chunks) - 1 else ' +'
    lines.append(f'        "{ch}"{suffix}')
lines.append('}')
open(sys.argv[2], "w", encoding="utf-8").write("\n".join(lines) + "\n")
PY

BUILD_DIR="${PROJECT_DIR}/build"
rm -rf "${BUILD_DIR}"
mkdir -p \
  "${BUILD_DIR}/compiled_res" \
  "${BUILD_DIR}/gen" \
  "${BUILD_DIR}/classes_shell" \
  "${BUILD_DIR}/classes_core" \
  "${BUILD_DIR}/dex_shell" \
  "${BUILD_DIR}/dex_core" \
  "${BUILD_DIR}/assets/ota"

echo "==> 1. Compilando recursos (aapt2 compile)..."
"${AAPT2}" compile --dir "${PROJECT_DIR}/res" -o "${BUILD_DIR}/compiled_res/resources.zip"

echo "==> 2. Gerando R.java preliminar..."
"${AAPT2}" link \
  -o "${BUILD_DIR}/prelim.apk" \
  -I "${PLATFORM_JAR}" \
  --manifest "${PROJECT_DIR}/AndroidManifest.xml" \
  --java "${BUILD_DIR}/gen" \
  --min-sdk-version 21 \
  --target-sdk-version 34 \
  -R "${BUILD_DIR}/compiled_res/resources.zip" \
  --auto-add-overlay

echo "==> 3. Compilando shell permanente (src_shell)..."
SHELL_FILES=()
while IFS= read -r -d '' f; do
  SHELL_FILES+=("$f")
done < <(find "${PROJECT_DIR}/src_shell" "${BUILD_DIR}/gen" -name "*.java" -print0)

"${JAVAC}" \
  -encoding UTF-8 \
  -source 1.8 -target 1.8 \
  -bootclasspath "${PLATFORM_JAR}" \
  -classpath "${PLATFORM_JAR}" \
  -d "${BUILD_DIR}/classes_shell" \
  "${SHELL_FILES[@]}"

echo "==> 4. Compilando core dinamico (src_core)..."
CORE_FILES=()
while IFS= read -r -d '' f; do
  CORE_FILES+=("$f")
done < <(find "${PROJECT_DIR}/src_core" -name "*.java" -print0)

"${JAVAC}" \
  -encoding UTF-8 \
  -source 1.8 -target 1.8 \
  -bootclasspath "${PLATFORM_JAR}" \
  -classpath "${PLATFORM_JAR}:${BUILD_DIR}/classes_shell" \
  -d "${BUILD_DIR}/classes_core" \
  "${CORE_FILES[@]}"

echo "==> 5. Gerando ota/core.jar (d8 somente classes_core)..."
CORE_CLASS_FILES=()
while IFS= read -r -d '' f; do
  CORE_CLASS_FILES+=("$f")
done < <(find "${BUILD_DIR}/classes_core" -name "*.class" -print0)

"${D8}" \
  --release \
  --min-api 21 \
  --lib "${PLATFORM_JAR}" \
  --classpath "${BUILD_DIR}/classes_shell" \
  --output "${BUILD_DIR}/dex_core" \
  "${CORE_CLASS_FILES[@]}"

python3 - "${BUILD_DIR}/dex_core/classes.dex" "${PROJECT_DIR}/ota/core.jar" <<'PY'
import sys, zipfile
dex_path, jar_path = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(jar_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
    zi = zipfile.ZipInfo("classes.dex", date_time=(2026, 1, 1, 0, 0, 0))
    zi.compress_type = zipfile.ZIP_DEFLATED
    with open(dex_path, "rb") as f:
        zf.writestr(zi, f.read())
PY

echo "==> 6. Gerando e assinando ota/manifest.json (RSA-2048)..."
python3 - "${PROJECT_DIR}" "${PRIV_PEM}" "${BUMP_DEX}" "${BUMP_WEB}" "${WITH_APK_HASH}" <<'PY'
import base64
import hashlib
import json
import os
import subprocess
import sys
import tempfile

proj, priv_pem, bump_dex, bump_web, with_apk_hash = (
    sys.argv[1],
    sys.argv[2],
    int(sys.argv[3]),
    int(sys.argv[4]),
    int(sys.argv[5]),
)

ota_dir = os.path.join(proj, "ota")
manifest_path = os.path.join(ota_dir, "manifest.json")
config_path = os.path.join(ota_dir, "config.json")
css_path = os.path.join(ota_dir, "style.css")
js_path = os.path.join(ota_dir, "nav.js")
jar_path = os.path.join(ota_dir, "core.jar")
apk_path = os.path.join(proj, "redecanais.apk")

prev = {}
if os.path.isfile(manifest_path):
    with open(manifest_path, "r", encoding="utf-8") as f:
        prev = json.load(f)

with open(config_path, "r", encoding="utf-8") as f:
    cfg = json.load(f)

web_ver = max(int(prev.get("webVersion", cfg.get("webVersion", 1))), int(cfg.get("webVersion", 1)))
dex_ver = int(prev.get("dexVersion", 1))
min_shell = int(prev.get("minShellVersion", 1))

if bump_web:
    web_ver += 1
if bump_dex:
    dex_ver += 1

if cfg.get("webVersion") != web_ver:
    cfg["webVersion"] = web_ver
    with open(config_path, "w", encoding="utf-8") as f:
        json.dump(cfg, f, indent=2, ensure_ascii=False)
        f.write("\n")

def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()

def sign_bytes(data_bytes):
    p = subprocess.run(
        ["openssl", "dgst", "-sha256", "-sign", priv_pem],
        input=data_bytes,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=True,
    )
    return base64.b64encode(p.stdout).decode("ascii")

cfg_sha = sha256_file(config_path)
css_sha = sha256_file(css_path)
js_sha = sha256_file(js_path)
dex_sha = sha256_file(jar_path)
apk_sha = sha256_file(apk_path) if (with_apk_hash and os.path.isfile(apk_path)) else ""

with open(jar_path, "rb") as f:
    jar_bytes = f.read()
dex_sig = sign_bytes(jar_bytes)

canonical = f"{web_ver}|{cfg_sha}|{css_sha}|{js_sha}|{dex_ver}|{dex_sha}|{min_shell}|{apk_sha}".encode("utf-8")
manifest_sig = sign_bytes(canonical)

pub_pem = subprocess.run(
    ["openssl", "pkey", "-in", priv_pem, "-pubout"],
    stdout=subprocess.PIPE,
    stderr=subprocess.PIPE,
    check=True,
).stdout

with tempfile.NamedTemporaryFile(delete=False) as tf:
    tf.write(pub_pem)
    pub_pem_path = tf.name

try:
    for label, data, sig_b64 in [("core.jar", jar_bytes, dex_sig), ("manifest", canonical, manifest_sig)]:
        with tempfile.NamedTemporaryFile(delete=False) as sf:
            sf.write(base64.b64decode(sig_b64))
            sig_path = sf.name
        try:
            subprocess.run(
                ["openssl", "dgst", "-sha256", "-verify", pub_pem_path, "-signature", sig_path],
                input=data,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                check=True,
            )
        finally:
            os.unlink(sig_path)
finally:
    os.unlink(pub_pem_path)

manifest = {
    "webVersion": web_ver,
    "configSha256": cfg_sha,
    "cssSha256": css_sha,
    "jsSha256": js_sha,
    "dexVersion": dex_ver,
    "dexSha256": dex_sha,
    "dexSig": dex_sig,
    "minShellVersion": min_shell,
    "apkUrl": "https://github.com/comeraperuibe944/redecanais-tv/releases/latest/download/redecanais.apk",
    "apkSha256": apk_sha,
    "manifestSig": manifest_sig,
}

with open(manifest_path, "w", encoding="utf-8") as f:
    json.dump(manifest, f, indent=2)
    f.write("\n")

print(f"Manifest OTA v{dex_ver} (web v{web_ver}, minShell v{min_shell}) assinado e verificado.")
PY

if [ "${OTA_ONLY}" -eq 1 ]; then
  ls -lh "${PROJECT_DIR}/ota/core.jar" "${PROJECT_DIR}/ota/manifest.json"
  echo "==> Pacote OTA pronto (sem reconstruir APK)."
  exit 0
fi

echo "==> 7. Embutindo fallback offline em assets/ota/..."
cp "${PROJECT_DIR}/ota/manifest.json" \
   "${PROJECT_DIR}/ota/config.json" \
   "${PROJECT_DIR}/ota/style.css" \
   "${PROJECT_DIR}/ota/nav.js" \
   "${PROJECT_DIR}/ota/core.jar" \
   "${BUILD_DIR}/assets/ota/"

echo "==> 8. Linkando APK final com assets OTA..."
"${AAPT2}" link \
  -o "${BUILD_DIR}/unaligned.apk" \
  -I "${PLATFORM_JAR}" \
  --manifest "${PROJECT_DIR}/AndroidManifest.xml" \
  --min-sdk-version 21 \
  --target-sdk-version 34 \
  -R "${BUILD_DIR}/compiled_res/resources.zip" \
  -A "${BUILD_DIR}/assets" \
  --auto-add-overlay

echo "==> 9. Gerando classes.dex do shell (d8 somente classes_shell)..."
SHELL_CLASS_FILES=()
while IFS= read -r -d '' f; do
  SHELL_CLASS_FILES+=("$f")
done < <(find "${BUILD_DIR}/classes_shell" -name "*.class" -print0)

"${D8}" \
  --release \
  --min-api 21 \
  --lib "${PLATFORM_JAR}" \
  --output "${BUILD_DIR}/dex_shell" \
  "${SHELL_CLASS_FILES[@]}"

python3 - "${BUILD_DIR}/unaligned.apk" "${BUILD_DIR}/dex_shell/classes.dex" <<'PY'
import sys, zipfile
apk_path, dex_path = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk_path, "a", compression=zipfile.ZIP_DEFLATED) as zf:
    zf.write(dex_path, "classes.dex")
PY

echo "==> 10. Alinhando APK (zipalign)..."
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
echo "==> 11. Assinando APK (apksigner v1+v2+v3)..."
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

echo "==> 12. Verificando assinatura e metadados do APK..."
"${APKSIGNER}" verify --verbose "${OUT_APK}"
"${AAPT2}" dump badging "${OUT_APK}" | head -n 30

ls -lh "${OUT_APK}"
echo "==> APK pronto em: ${OUT_APK}"
