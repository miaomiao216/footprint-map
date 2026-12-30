#!/bin/bash
SSH="ssh -i $HOME/.ssh/id_ed25519 -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 -o ServerAliveInterval=15 -o ProxyCommand='python3 $HOME/workspace/tools/connect_proxy.py %h %p'"
LH=$(sha256sum "$HOME/workspace/your_files/足迹地图.apk" | cut -d' ' -f1)
echo "local $LH"
for i in $(seq 1 40); do
  echo "attempt $i $(date +%T)"
  rsync -az --partial --inplace --timeout=120 -e "$SSH" "$HOME/workspace/your_files/足迹地图.apk" ecs-user@100.119.238.12:~/footprint-update/footprint.apk.part && { echo RSYNC_OK; break; }
  RH=$(timeout 40 ~/workspace/tools/ssh-ecs.sh 'sha256sum ~/footprint-update/footprint.apk.part' 2>/dev/null | cut -d' ' -f1)
  echo "remote $RH"
  [ "$RH" = "$LH" ] && { echo HASH_OK; break; }
  sleep 5
done
timeout 60 ~/workspace/tools/ssh-ecs.sh "RH=\$(sha256sum ~/footprint-update/footprint.apk.part | cut -d' ' -f1); echo remote \$RH; if [ \"\$RH\" = \"$LH\" ]; then mv ~/footprint-update/footprint.apk.part ~/footprint-update/footprint.apk; printf '%s' '{\"versionCode\": 55, \"versionName\": \"1.54\", \"apkUrl\": \"https://miaomiao-ecs.tail28f3b2.ts.net/footprint.apk\", \"notes\": \"足迹星图：城市整块点亮+区县马赛克+探索面板+平滑定位跟随+到达卡片+回放速度曲线\"}' > ~/footprint-update/version.json; echo PUBLISHED; else echo HASH_MISMATCH; fi; curl -s http://127.0.0.1:18080/version.json; echo; ls -l ~/footprint-update/footprint.apk; curl -s -o /dev/null -w 'apk %{http_code} %{size_download}\n' http://127.0.0.1:18080/footprint.apk"
echo PUB_DONE
