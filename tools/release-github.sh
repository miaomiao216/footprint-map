#!/bin/bash
# 每版必做：把对应版本 APK 发到 GitHub Releases（用户 2027-01-02 定）。
# 用法: tools/release-github.sh <versionName> <versionCode> <apk路径> [release说明文件]
# 例:   tools/release-github.sh 1.58 59 releases/footprint-59.apk
# 资产名固定 footprint-map-v<versionName>.apk；已存在同名资产时只核对哈希，不覆盖。
set -euo pipefail
VER="${1:?versionName 如 1.58}"; CODE="${2:?versionCode 如 59}"; APK="${3:?apk 路径}"; NOTES="${4:-}"
REPO="miaomiao216/footprint-map"
export GH_CONFIG_DIR="${GH_CONFIG_DIR:-$HOME/workspace/projects/footprint-map-github/.gh-config}"
AAPT2="$HOME/workspace/tools/android-sdk/build-tools/34.0.0/aapt2"
[ -f "$APK" ] || { echo "APK 不存在: $APK"; exit 1; }
BADGING_ALL="$("$AAPT2" dump badging "$APK")"
BADGING="${BADGING_ALL%%$'\n'*}"
echo "$BADGING"
echo "$BADGING" | grep -q "versionCode='$CODE'" || { echo "versionCode 与 $CODE 不符，停"; exit 1; }
echo "$BADGING" | grep -q "versionName='$VER'" || { echo "versionName 与 $VER 不符，停"; exit 1; }
SHA="$(sha256sum "$APK" | cut -d' ' -f1)"; SIZE="$(stat -c%s "$APK")"
ASSET="footprint-map-v${VER}.apk"; TAG="v${VER}"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
cp "$APK" "$TMP/$ASSET"
if [ -z "$NOTES" ]; then
  NOTES="$TMP/notes.md"
  cat > "$NOTES" <<EOF
足迹地图 v${VER} (versionCode ${CODE})

## 下载安装
- 在下方 Assets 点 \`$ASSET\` 下载，安卓手机打开安装（Android 8.0+）；提示未知来源时允许浏览器/文件管理器安装。
- 已装旧版可直接覆盖安装，数据保留；之后可在应用内增量更新。
- debug 签名自用包。SHA256: \`$SHA\`（$SIZE 字节）
EOF
fi
echo "tag=$TAG asset=$ASSET size=$SIZE sha256=$SHA"
if gh release view "$TAG" -R "$REPO" >/dev/null 2>&1; then
  if gh release view "$TAG" -R "$REPO" --json assets --jq '.assets[].name' | grep -qx "$ASSET"; then
    echo "Release 与资产已存在，只核对哈希"
  else
    gh release upload "$TAG" "$TMP/$ASSET" -R "$REPO"
  fi
else
  gh release create "$TAG" "$TMP/$ASSET" -R "$REPO" --title "足迹地图 v${VER}" --notes-file "$NOTES"
fi
DIGEST="$(gh api "repos/$REPO/releases/tags/$TAG" --jq ".assets[] | select(.name==\"$ASSET\") | .digest")"
echo "remote digest: $DIGEST"
[ "$DIGEST" = "sha256:$SHA" ] || { echo "远程资产哈希不一致，停"; exit 1; }
echo "RELEASE_OK https://github.com/$REPO/releases/tag/$TAG"
echo "DOWNLOAD https://github.com/$REPO/releases/download/$TAG/$ASSET"
