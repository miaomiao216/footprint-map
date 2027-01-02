#!/bin/bash
# v1.60 发布：保存修复（原生耐久存储）；1.59 走增量补丁，全量走加速源
set -e
PROJ="$HOME/workspace/projects/footprint-map"
SSH="ssh -i $HOME/.ssh/id_ed25519 -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 -o ServerAliveInterval=15 -o ProxyCommand='python3 $HOME/workspace/tools/connect_proxy.py %h %p'"
python3 "$PROJ/tools/make_patch.py" make "$PROJ/releases/footprint-60.apk" "$PROJ/releases/footprint-61.apk" /tmp/patch-60-61.fpd
LH=$(sha256sum "$PROJ/releases/footprint-61.apk" | cut -d' ' -f1)
BASE_SHA=$(sha256sum "$PROJ/releases/footprint-60.apk" | cut -d' ' -f1)
PSIZE=$(stat -c%s /tmp/patch-60-61.fpd)
ASIZE=$(stat -c%s "$PROJ/releases/footprint-61.apk")
echo "apk $LH base $BASE_SHA patch_size $PSIZE apk_size $ASIZE"
for i in 1 2 3 4 5; do
  rsync -az --timeout=120 -e "$SSH" /tmp/patch-60-61.fpd ecs-user@100.119.238.12:~/footprint-update/patch-60-61.fpd && break
  sleep 5
done
timeout 180 "$HOME/workspace/tools/ssh-ecs.sh" "
set -e
cd ~/footprint-update
python3 make_patch.py apply footprint.apk patch-60-61.fpd footprint-61.apk.new
RH=\$(sha256sum footprint-61.apk.new | cut -d' ' -f1)
echo remote_apk \$RH
[ \"\$RH\" = \"$LH\" ] || { echo HASH_MISMATCH; exit 1; }
cp footprint.apk footprint-60.apk.bak
mv footprint-61.apk.new footprint.apk
cat > version.json <<JSON
{\"versionCode\": 61, \"versionName\": \"1.60\", \"apkUrl\": \"https://gh-proxy.com/https://github.com/miaomiao216/footprint-map/releases/download/v1.60/footprint-map-v1.60.apk\", \"apkUrls\": [\"https://ghproxy.vip/https://github.com/miaomiao216/footprint-map/releases/download/v1.60/footprint-map-v1.60.apk\", \"https://github.com/miaomiao216/footprint-map/releases/download/v1.60/footprint-map-v1.60.apk\", \"https://miaomiao-ecs.tail28f3b2.ts.net/footprint.apk\"], \"apkSize\": $ASIZE, \"apkSha256\": \"$LH\", \"patchUrl\": \"https://miaomiao-ecs.tail28f3b2.ts.net/patch-60-61.fpd\", \"patchBaseVersionCode\": 60, \"patchBaseSha256\": \"$BASE_SHA\", \"patchSize\": $PSIZE, \"patches\": [{\"baseVersionCode\": 60, \"url\": \"https://miaomiao-ecs.tail28f3b2.ts.net/patch-60-61.fpd\", \"baseSha256\": \"$BASE_SHA\", \"size\": $PSIZE}], \"notes\": \"保存修复：打卡日志原生落盘，保存不再被存储配额挡住（另含1.59更新下载/1.57打卡修复）\"}
JSON
systemctl is-active footprint-update footprint-account
curl -s http://127.0.0.1:18080/version.json; echo
curl -s -o /dev/null -w 'patch %{http_code} %{size_download}\\n' http://127.0.0.1:18080/patch-60-61.fpd
sha256sum footprint.apk
echo PUBLISHED
"
echo PUB_DONE
