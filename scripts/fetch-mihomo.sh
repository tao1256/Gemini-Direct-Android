#!/usr/bin/env bash
# Fetch and verify the official MetaCubeX/mihomo ARM64 core for the embedded proxy.
#
# Usage:
#   bash scripts/fetch-mihomo.sh          # skip when the local binary is already valid
#   bash scripts/fetch-mihomo.sh --force  # force a fresh download
#
# The script downloads the official release asset
#   mihomo-android-arm64-v8-v1.19.35.gz
# from https://github.com/MetaCubeX/mihomo/releases/tag/v1.19.35, decompresses it to
#   app/src/main/jniLibs/arm64-v8a/libmihomo.so
# and refuses to keep the file unless the SHA-256 of the DECOMPRESSED binary matches
# the pinned constant below. A mismatch deletes the file and exits with status 1.
set -euo pipefail

MIHOMO_VERSION="1.19.35"
ASSET_NAME="mihomo-android-arm64-v8-v${MIHOMO_VERSION}.gz"
DOWNLOAD_URL="https://github.com/MetaCubeX/mihomo/releases/download/v${MIHOMO_VERSION}/${ASSET_NAME}"
EXPECTED_SHA256="e46bfa99847ccfd88e68cd5b3afc522d90b132fd7b699ea92f4527ef13f86a79"

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd -- "${SCRIPT_DIR}/.." && pwd)"
TARGET_DIR="${REPO_ROOT}/app/src/main/jniLibs/arm64-v8a"
TARGET_FILE="${TARGET_DIR}/libmihomo.so"

FORCE=0
for arg in "$@"; do
  case "${arg}" in
    -f|--force) FORCE=1 ;;
    -h|--help)
      echo "Usage: bash scripts/fetch-mihomo.sh [--force]"
      echo "Downloads MetaCubeX/mihomo v${MIHOMO_VERSION} (${ASSET_NAME}) and verifies its SHA-256."
      exit 0
      ;;
    *)
      echo "ERROR: unknown argument: ${arg}" >&2
      exit 2
      ;;
  esac
done

# Pick an available SHA-256 implementation (Linux / macOS / CI runners).
sha256_of() {
  local file="$1"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "${file}" | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "${file}" | awk '{print $1}'
  elif command -v openssl >/dev/null 2>&1; then
    openssl dgst -sha256 "${file}" | awk '{print $NF}'
  else
    echo "ERROR: no SHA-256 tool found (need sha256sum, shasum or openssl)" >&2
    return 1
  fi
}

is_verified() {
  local file="$1"
  [ -f "${file}" ] || return 1
  local actual
  actual="$(sha256_of "${file}" | tr 'A-F' 'a-f')"
  [ "${actual}" = "${EXPECTED_SHA256}" ]
}

if [ "${FORCE}" -eq 0 ] && is_verified "${TARGET_FILE}"; then
  echo "OK: ${TARGET_FILE} already exists and matches SHA-256 ${EXPECTED_SHA256}"
  echo "    (skipping download; use --force to re-fetch)"
  exit 0
fi

mkdir -p "${TARGET_DIR}"

TMP_DIR="$(mktemp -d)"
TMP_GZ="${TMP_DIR}/${ASSET_NAME}"
TMP_BIN="${TMP_DIR}/libmihomo.so"
cleanup() {
  rm -rf "${TMP_DIR}"
}
trap cleanup EXIT

echo "Downloading MetaCubeX/mihomo v${MIHOMO_VERSION} (${ASSET_NAME}) ..."
if command -v curl >/dev/null 2>&1; then
  curl -fL --retry 3 --retry-delay 2 -o "${TMP_GZ}" "${DOWNLOAD_URL}"
elif command -v wget >/dev/null 2>&1; then
  wget -O "${TMP_GZ}" "${DOWNLOAD_URL}"
else
  echo "ERROR: neither curl nor wget is available" >&2
  exit 1
fi

if [ ! -s "${TMP_GZ}" ]; then
  echo "ERROR: downloaded archive is empty: ${TMP_GZ}" >&2
  exit 1
fi

echo "Decompressing ${ASSET_NAME} ..."
if ! gzip -dc "${TMP_GZ}" > "${TMP_BIN}"; then
  echo "ERROR: gzip decompression failed" >&2
  exit 1
fi

ACTUAL_SHA256="$(sha256_of "${TMP_BIN}" | tr 'A-F' 'a-f')"
if [ "${ACTUAL_SHA256}" != "${EXPECTED_SHA256}" ]; then
  echo "ERROR: SHA-256 mismatch — refusing to install the binary." >&2
  echo "  expected: ${EXPECTED_SHA256}" >&2
  echo "  actual:   ${ACTUAL_SHA256}" >&2
  rm -f "${TARGET_FILE}" "${TMP_BIN}" || true
  exit 1
fi

install -m 0644 "${TMP_BIN}" "${TARGET_FILE}"
if [ "$(sha256_of "${TARGET_FILE}" | tr 'A-F' 'a-f')" != "${EXPECTED_SHA256}" ]; then
  echo "ERROR: installed file failed final SHA-256 verification" >&2
  rm -f "${TARGET_FILE}" || true
  exit 1
fi

echo "OK: installed ${TARGET_FILE}"
echo "    SHA-256 ${EXPECTED_SHA256} verified."
echo "    Remember: this binary is intentionally git-ignored and must never be committed."
