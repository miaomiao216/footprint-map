#!/bin/bash
SSH="ssh -i $HOME/.ssh/id_ed25519 -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 -o ServerAliveInterval=15 -o ProxyCommand='python3 $HOME/workspace/tools/connect_proxy.py %h %p'"
for i in 1 2 3 4 5 6 7 8; do
  echo "attempt $i $(date +%T)"
  rsync -az --partial --inplace --timeout=120 -e "$SSH" "$HOME/workspace/your_files/足迹地图.apk" ecs-user@100.119.238.12:~/footprint-update/footprint.apk.part && { echo RSYNC_OK; break; }
  sleep 5
done
~/workspace/tools/ssh-ecs.sh 'ls -lh ~/footprint-update/footprint.apk.part; sha256sum ~/footprint-update/footprint.apk.part'
echo PUB_DONE
