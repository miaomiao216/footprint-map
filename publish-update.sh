#!/bin/bash
# 发布新版到 ECS 更新源（~/footprint-update，经 Tailscale Funnel 公网 HTTPS 暴露）
# 用法: ./publish-update.sh <versionCode> <versionName> <更新说明>
set -e
VC="$1"; VN="$2"; NOTES="$3"
APK="$HOME/workspace/your_files/足迹地图.apk"
base64 -w0 "$APK" | "$HOME/workspace/tools/ssh-ecs.sh" 'base64 -d > ~/footprint-update/footprint.apk'
cat > /tmp/version.json <<EOF
{"versionCode": $VC, "versionName": "$VN", "apkUrl": "https://miaomiao-ecs.tail28f3b2.ts.net/footprint.apk", "notes": "$NOTES"}
EOF
base64 -w0 /tmp/version.json | "$HOME/workspace/tools/ssh-ecs.sh" 'base64 -d > ~/footprint-update/version.json && curl -s http://127.0.0.1:18080/version.json && ls -lh ~/footprint-update/'
