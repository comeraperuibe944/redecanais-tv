#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${PROJECT_DIR}"

BUMP_FLAGS=()
COMMIT_MSG="${1:-}"

if [ -n "${COMMIT_MSG}" ] && [ "${COMMIT_MSG#--}" != "${COMMIT_MSG}" ]; then
  echo "Uso: $0 \"mensagem opcional do commit\"" >&2
  exit 1
fi

CHANGED="$(git status --porcelain ota/ src_core/)"
if echo "${CHANGED}" | grep -q "src_core/"; then
  BUMP_FLAGS+=("--bump-dex")
fi
if echo "${CHANGED}" | grep -q -E "ota/(config\.json|style\.css|nav\.js)"; then
  BUMP_FLAGS+=("--bump-web")
fi

if [ "${#BUMP_FLAGS[@]}" -eq 0 ]; then
  BUMP_FLAGS=("--bump-dex" "--bump-web")
fi

./build.sh --ota-only "${BUMP_FLAGS[@]}"

DEX_VER="$(python3 -c "import json; print(json.load(open('ota/manifest.json'))['dexVersion'])")"
WEB_VER="$(python3 -c "import json; print(json.load(open('ota/manifest.json'))['webVersion'])")"

if [ -z "${COMMIT_MSG}" ]; then
  COMMIT_MSG="ota: core v${DEX_VER}, web v${WEB_VER}"
fi

git add ota/ src_core/
git commit -m "${COMMIT_MSG}"
git push origin main

echo "==> OTA publicado no GitHub (core v${DEX_VER}, web v${WEB_VER})."
