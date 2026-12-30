#!/bin/bash
SSH="ssh -i $HOME/.ssh/id_ed25519 -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 -o ServerAliveInterval=10 -o ProxyCommand='python3 $HOME/workspace/tools/connect_proxy.py %h %p'"
LH=$(sha256sum "$HOME/workspace/your_files/足迹地图.apk" | cut -d' ' -f1)
for i in $(seq 1 40); do
  echo "attempt $i $(date +%T)"
  rsync -az --partial --inplace --timeout=120 -e "$SSH" "$HOME/workspace/your_files/足迹地图.apk" ecs-user@100.119.238.12:~/footprint-update/footprint.apk.part && { echo RSYNC_OK; break; }
  RH=$(timeout 40 ~/workspace/tools/ssh-ecs.sh 'sha256sum ~/footprint-update/footprint.apk.part' 2>/dev/null | cut -d' ' -f1)
  echo "remote $RH local $LH"
  [ "$RH" = "$LH" ] && { echo HASH_OK; break; }
  sleep 5
done
timeout 60 ~/workspace/tools/ssh-ecs.sh 'sha256sum ~/footprint-update/footprint.apk.part; ls -l ~/footprint-update/footprint.apk.part'
echo PUB_DONE
