#!/bin/bash
# v1.58 发布：增量补丁 + Range 服务器 + 镜像全量
set -e
PROJ="$HOME/workspace/projects/footprint-map"
SSH="ssh -i $HOME/.ssh/id_ed25519 -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 -o ServerAliveInterval=15 -o ProxyCommand='python3 $HOME/workspace/tools/connect_proxy.py %h %p'"
MIRROR="https://muse.ai/files/1402388026301682/30125761800380485/dg3tmrvr080e7rxcxeq8qry1/____.apk"
python3 "$PROJ/tools/make_patch.py" make "$PROJ/releases/footprint-58.apk" "$PROJ/releases/footprint-59.apk" /tmp/patch-58-59.fpd
LH=$(sha256sum "$PROJ/releases/footprint-59.apk" | cut -d' ' -f1)
PH=$(sha256sum /tmp/patch-58-59.fpd | cut -d' ' -f1)
echo "apk $LH patch $PH"
# 上传补丁+服务器脚本（小文件）
rsync -az --timeout=120 -e "$SSH" /tmp/patch-58-59.fpd ecs-user@100.119.238.12:~/footprint-update/patch-58-59.fpd
rsync -az --timeout=120 -e "$SSH" "$PROJ/server/update_server.py" ecs-user@100.119.238.12:~/footprint-update/update_server.py
# 上传全量 APK（增量 rsync，只传改动块）
for i in $(seq 1 40); do
  echo "apk attempt $i $(date +%T)"
  rsync -az --partial --inplace --timeout=120 -e "$SSH" "$PROJ/releases/footprint-59.apk" ecs-user@100.119.238.12:~/footprint-update/footprint.apk.part && break
  sleep 5
done
timeout 120 "$HOME/workspace/tools/ssh-ecs.sh" "
set -e
RH=\$(sha256sum ~/footprint-update/footprint.apk.part | cut -d' ' -f1)
echo remote_apk \$RH
[ \"\$RH\" = \"$LH\" ] || { echo HASH_MISMATCH; exit 1; }
mv ~/footprint-update/footprint.apk.part ~/footprint-update/footprint.apk
# 换 Range 服务器（systemd）
sudo cp /etc/systemd/system/footprint-update.service /etc/systemd/system/footprint-update.service.bak
sudo sed -i 's|ExecStart=.*|ExecStart=/usr/bin/python3 /home/ecs-user/footprint-update/update_server.py 18080 /home/ecs-user/footprint-update|' /etc/systemd/system/footprint-update.service
sudo systemctl daemon-reload
sudo systemctl restart footprint-update
sleep 2
systemctl is-active footprint-update
curl -s http://127.0.0.1:18080/version.json; echo
curl -s -o /dev/null -w 'range_test %{http_code} %{size_download}\n' -H 'Range: bytes=1000000-1999999' http://127.0.0.1:18080/footprint.apk
curl -sI http://127.0.0.1:18080/footprint.apk | head -6
printf '%s' '{\"versionCode\": 59, \"versionName\": \"1.58\", \"apkUrl\": \"$MIRROR\", \"apkUrls\": [\"https://miaomiao-ecs.tail28f3b2.ts.net/footprint.apk\"], \"apkSize\": 33225260, \"apkSha256\": \"$LH\", \"patchUrl\": \"https://miaomiao-ecs.tail28f3b2.ts.net/patch-58-59.fpd\", \"patchBaseVersionCode\": 58, \"patchBaseSha256\": \"9eaba5d2d1fc93089a4326b608ca601e42461bacf1e9008aa5f1c4fc8cac04dd\", \"patchSize\": 32315, \"notes\": \"更新提速：增量更新只下几十KB+断点续传+显示下载速度（另含1.57打卡修复）\"}' > ~/footprint-update/version.json
echo PUBLISHED
curl -s http://127.0.0.1:18080/version.json; echo
ls -lh ~/footprint-update/footprint.apk ~/footprint-update/patch-58-59.fpd
"
echo PUB_DONE
