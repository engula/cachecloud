#!/usr/bin/env bash
# 用法: CPA_AK=... CPA_SK=... bash cpa-curl.sh METHOD PATH ['JSON_BODY'] [BASE_URL]
set -euo pipefail

if [ "$#" -lt 2 ]; then
  echo "用法: CPA_AK=... CPA_SK=... bash $0 METHOD PATH ['JSON_BODY'] [BASE_URL]" >&2
  exit 1
fi

METHOD="$1"
PATH_Q="$2"
BODY="${3:-}"
BASE="${4:-http://127.0.0.1:8081}"
PATH_ONLY="${PATH_Q%%\?*}"   # 签名仅使用不含查询串的 URI 路径

TS="$(date +%s)"
NONCE="${CPA_NONCE:-$(cat /proc/sys/kernel/random/uuid 2>/dev/null || uuidgen)}"
BODY_HASH="$(printf '%s' "$BODY" | openssl dgst -sha256 -hex | awk '{print $NF}')"
SIG="$(printf '%s\n%s\n%s\n%s\n%s' "$METHOD" "$PATH_ONLY" "$TS" "$NONCE" "$BODY_HASH" | openssl dgst -sha256 -hmac "$CPA_SK" -binary | base64)"

ARGS=(
  -s
  -X "$METHOD"
  "$BASE$PATH_Q"
  -H "X-CPA-Access-Key: $CPA_AK"
  -H "X-CPA-Timestamp: $TS"
  -H "X-CPA-Nonce: $NONCE"
  -H "X-CPA-Signature: $SIG"
)
if [ -n "$BODY" ]; then
  ARGS+=(-H 'Content-Type: application/json' -d "$BODY")
fi

curl "${ARGS[@]}"
echo
