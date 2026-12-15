#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "${PROJECT_DIR}"

TAG="${1:-}"
if [ -z "${TAG}" ]; then
  VER_NAME="$(python3 -c "import xml.etree.ElementTree as ET; print(ET.parse('AndroidManifest.xml').getroot().attrib['{http://schemas.android.com/apk/res/android}versionName'])")"
  TAG="v${VER_NAME}"
fi

TOKEN_FILE="${HOME}/.config/antigravity/github_token"
if [ ! -f "${TOKEN_FILE}" ]; then
  echo "Token do GitHub nao encontrado em ${TOKEN_FILE}" >&2
  exit 1
fi
GITHUB_TOKEN="$(tr -d '[:space:]' < "${TOKEN_FILE}")"
REPO="comeraperuibe944/redecanais-tv"

./build.sh
git push origin main

RELEASE_JSON="$(python3 - "${GITHUB_TOKEN}" "${REPO}" "${TAG}" <<'PY'
import json
import sys
import urllib.error
import urllib.request

token, repo, tag = sys.argv[1], sys.argv[2], sys.argv[3]
headers = {
    "Authorization": f"token {token}",
    "Accept": "application/vnd.github+json",
    "User-Agent": "redecanais-tv-release-script",
}

def req(url, method="GET", data=None):
    r = urllib.request.Request(url, data=data, headers=headers, method=method)
    with urllib.request.urlopen(r, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))

try:
    rel = req(f"https://api.github.com/repos/{repo}/releases/tags/{tag}")
except urllib.error.HTTPError as e:
    if e.code != 404:
        raise
    payload = json.dumps({
        "tag_name": tag,
        "name": f"RedeCanais TV {tag}",
        "body": f"Instalador APK {tag} para Android TV, Google TV, Fire TV Stick e celular.",
        "draft": False,
        "prerelease": False,
    }).encode("utf-8")
    rel = req(f"https://api.github.com/repos/{repo}/releases", method="POST", data=payload)

print(json.dumps({"id": rel["id"], "upload_url": rel["upload_url"]}))
PY
)"

python3 - "${GITHUB_TOKEN}" "${REPO}" "${RELEASE_JSON}" "${PROJECT_DIR}/redecanais.apk" <<'PY'
import json
import sys
import urllib.request

token, repo, rel_raw, apk_path = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
rel = json.loads(rel_raw)
rel_id = rel["id"]
headers = {
    "Authorization": f"token {token}",
    "Accept": "application/vnd.github+json",
    "User-Agent": "redecanais-tv-release-script",
}

assets_url = f"https://api.github.com/repos/{repo}/releases/{rel_id}/assets"
with urllib.request.urlopen(urllib.request.Request(assets_url, headers=headers), timeout=20) as resp:
    assets = json.loads(resp.read().decode("utf-8"))

for a in assets:
    if a.get("name") == "redecanais.apk":
        del_req = urllib.request.Request(
            f"https://api.github.com/repos/{repo}/releases/assets/{a['id']}",
            headers=headers,
            method="DELETE",
        )
        urllib.request.urlopen(del_req, timeout=20).read()

upload_base = rel["upload_url"].split("{", 1)[0]
with open(apk_path, "rb") as f:
    apk_bytes = f.read()

up_headers = dict(headers)
up_headers["Content-Type"] = "application/vnd.android.package-archive"
up_req = urllib.request.Request(
    f"{upload_base}?name=redecanais.apk",
    data=apk_bytes,
    headers=up_headers,
    method="POST",
)
with urllib.request.urlopen(up_req, timeout=60) as resp:
    out = json.loads(resp.read().decode("utf-8"))
print("Asset publicado:", out.get("browser_download_url"))
PY
