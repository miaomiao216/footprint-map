#!/bin/bash
SSH="ssh -i $HOME/.ssh/id_ed25519 -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 -o ServerAliveInterval=15 -o ProxyCommand='python3 $HOME/workspace/tools/connect_proxy.py %h %p'"
cd $HOME/workspace/projects/footprint-map/web-dist
for i in 1 2 3 4 5 6 7 8; do
  echo "attempt $i $(date +%T)"
  rsync -az --partial --inplace --timeout=120 -e "$SSH" index.html sw.js planet-data.js earth-data.js sky-data.js ecs-user@100.119.238.12:~/footprint-update/web/ && { echo WEB_OK; break; }
  sleep 5
done
sha256sum index.html sw.js planet-data.js earth-data.js sky-data.js
~/workspace/tools/ssh-ecs.sh 'cd ~/footprint-update/web && sha256sum index.html sw.js planet-data.js earth-data.js sky-data.js; curl -s -o /dev/null -w "web %{http_code}\n" http://127.0.0.1:18080/web/'
echo WEB_DONE
