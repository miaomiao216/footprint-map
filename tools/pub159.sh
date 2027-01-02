#!/bin/bash
# v1.59 发布：加速源优先（gh-proxy 国内实测约567KB/s）+ 慢源自动切换客户端
set -e
PROJ="$HOME/workspace/projects/footprint-map"
SSH="ssh -i $HOME/.ssh/id_ed25519 -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 -o ServerAliveInterval=15 -o ProxyCommand='python3 $HOME/workspace/tools/connect_proxy.py %h %p'"
python3 "$PROJ/tools/make_patch.py" make "$PROJ/releases/footprint-59.apk" "$PROJ/releases/footprint-60.apk" /tmp/patch-59-60.fpd
LH=$(sha256sum "$PROJ/releases/footprint-60.apk" | cut -d' ' -f1)
BASE_SHA=$(sha256sum "$PROJ/releases/footprint-59.apk" | cut -d' ' -f1)
PSIZE=$(stat -c%s /tmp/patch-59-60.fpd)
echo "apk $LH base $BASE_SHA patch_size $PSIZE"
for i in 1 2 3 4 5; do
  rsync -az --timeout=120 -e "$SSH" /tmp/patch-59-60.fpd ecs-user@100.119.238.12:~/footprint-update/patch-59-60.fpd && break
  sleep 5
done
timeout 180 "$HOME/workspace/tools/ssh-ecs.sh" "
set -e
cd ~/footprint-update
# ECS 上用补丁重建全量包，避免整包上传
python3 make_patch.py apply footprint.apk patch-59-60.fpd footprint-60.apk.new
RH=\$(sha256sum footprint-60.apk.new | cut -d' ' -f1)
echo remote_apk \$RH
[ \"\$RH\" = \"$LH\" ] || { echo HASH_MISMATCH; exit 1; }
cp footprint.apk footprint-59.apk.bak
mv footprint-60.apk.new footprint.apk
cat > version.json <<JSON
{\"versionCode\": 60, \"versionName\": \"1.59\", \"apkUrl\": \"https://gh-proxy.com/https://github.com/miaomiao216/footprint-map/releases/download/v1.59/footprint-map-v1.59.apk\", \"apkUrls\": [\"https://ghproxy.vip/https://github.com/miaomiao216/footprint-map/releases/download/v1.59/footprint-map-v1.59.apk\", \"https://github.com/miaomiao216/footprint-map/releases/download/v1.59/footprint-map-v1.59.apk\", \"https://miaomiao-ecs.tail28f3b2.ts.net/footprint.apk\"], \"apkSize\": 33225260, \"apkSha256\": \"$LH\", \"patchUrl\": \"https://miaomiao-ecs.tail28f3b2.ts.net/patch-59-60.fpd\", \"patchBaseVersionCode\": 59, \"patchBaseSha256\": \"$BASE_SHA\", \"patchSize\": $PSIZE, \"patches\": [{\"baseVersionCode\": 59, \"url\": \"https://miaomiao-ecs.tail28f3b2.ts.net/patch-59-60.fpd\", \"baseSha256\": \"$BASE_SHA\", \"size\": $PSIZE}], \"notes\": \"更新下载修复：加速源优先+慢源自动切换，国内全量约1分钟（另含1.58增量更新/1.57打卡修复）\"}
JSON
systemctl is-active footprint-update footprint-account
curl -s http://127.0.0.1:18080/version.json; echo
curl -s -o /dev/null -w 'patch %{http_code} %{size_download}\n' http://127.0.0.1:18080/patch-59-60.fpd
curl -s -o /dev/null -w 'range %{http_code} %{size_download}\n' -H 'Range: bytes=1000000-1999999' http://127.0.0.1:18080/footprint.apk
sha256sum footprint.apk
echo PUBLISHED
"
echo PUB_DONE
