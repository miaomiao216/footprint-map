#!/bin/bash
# 生成网页版(PWA)到 web-dist/：复用 App 的 Web 资源，只在副本上注入 PWA 适配，不动安卓源码。
set -e
cd "$(dirname "$0")"
SRC=app/src/main/assets
OUT=web-dist
rm -rf "$OUT"
mkdir -p "$OUT"
cp -r "$SRC"/. "$OUT"/

# 图标：用 xxxhdpi 192 图标生成 192/512（PIL 放大，maskable 安全边距）
python3 - <<'PY'
from PIL import Image
im = Image.open("app/src/main/res/mipmap-xxxhdpi/ic_launcher.png").convert("RGBA")
im.save("web-dist/icon-192.png")
im.resize((512,512), Image.LANCZOS).save("web-dist/icon-512.png")
# apple-touch-icon 180，不透明底
bg = Image.new("RGBA",(180,180),(11,122,92,255))
bg.alpha_composite(im.resize((180,180), Image.LANCZOS))
bg.convert("RGB").save("web-dist/apple-touch-icon.png")
PY

cat > "$OUT/manifest.webmanifest" <<'JSON'
{
  "name": "足迹地图",
  "short_name": "足迹地图",
  "description": "3D地球足迹地图：打卡照片、轨迹点亮、好友互看",
  "lang": "zh-CN",
  "start_url": "./",
  "scope": "./",
  "display": "standalone",
  "orientation": "portrait",
  "background_color": "#02050c",
  "theme_color": "#0b7a5c",
  "icons": [
    {"src": "icon-192.png", "sizes": "192x192", "type": "image/png", "purpose": "any"},
    {"src": "icon-512.png", "sizes": "512x512", "type": "image/png", "purpose": "any maskable"}
  ]
}
JSON

# Service Worker：静态资源 cache-first（离线能开），API/瓦片不缓存走网络
cat > "$OUT/sw.js" <<JS
var CACHE="footprint-web-$(date +%Y%m%d%H%M)";
var CORE=["./","index.html","manifest.webmanifest","icon-192.png","icon-512.png","apple-touch-icon.png",
"leaflet/leaflet.css","leaflet/leaflet.js","labels-data.js","earth-data.js",
"three/three.min.js","planet-data.js","sky-data.js","maplibre/maplibre-gl.css","maplibre/maplibre-gl.js","maplibre/worker-data.js"];
self.addEventListener("install",function(e){
  e.waitUntil(caches.open(CACHE).then(function(c){return c.addAll(CORE)}).then(function(){return self.skipWaiting()}));
});
self.addEventListener("activate",function(e){
  e.waitUntil(caches.keys().then(function(ks){
    return Promise.all(ks.filter(function(k){return k!==CACHE}).map(function(k){return caches.delete(k)}));
  }).then(function(){return self.clients.claim()}));
});
self.addEventListener("fetch",function(e){
  var u=new URL(e.request.url);
  if(e.request.method!=="GET"||u.origin!==location.origin||u.pathname.indexOf("/api")===0)return;
  e.respondWith(caches.match(e.request,{ignoreSearch:true}).then(function(hit){
    var net=fetch(e.request).then(function(r){
      if(r&&r.ok){var cp=r.clone();caches.open(CACHE).then(function(c){c.put(e.request,cp)})}
      return r;
    }).catch(function(){return hit});
    return hit||net;
  }));
});
JS

# 在 index.html 副本上注入 PWA 头 + 网页版适配（API 同源、更新按钮、后台记录文案、SW 注册）
python3 - <<'PY'
import re
p="web-dist/index.html"
s=open(p,encoding="utf-8").read()

head='''<link rel="manifest" href="manifest.webmanifest">
<link rel="apple-touch-icon" href="apple-touch-icon.png">
<meta name="theme-color" content="#0b7a5c">
<meta name="mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-status-bar-style" content="black-translucent">
<meta name="apple-mobile-web-app-title" content="足迹地图">
'''
s=s.replace('<link rel="stylesheet" href="leaflet/leaflet.css">',
            head+'<link rel="stylesheet" href="leaflet/leaflet.css">',1)

# API 改同源（网页版与 /api 同域，避免跨域）
s=s.replace('var API_BASE="https://miaomiao-ecs.tail28f3b2.ts.net/api";',
            'var API_BASE=location.origin+"/api";',1)

# 后台记录文案：网页版做不到关掉页面记录，如实说明
s=s.replace('st.textContent="当前版本不支持后台记录，更新到最新版后可用。";',
            'st.textContent="网页版只在打开页面时记录轨迹；关掉页面也记录需用安卓 App。";',1)

inject='''<script>
/* 网页版适配：注册 Service Worker（可添加到主屏幕、离线打开） */
if("serviceWorker" in navigator){navigator.serviceWorker.register("sw.js").catch(function(){})}
window.addEventListener("load",function(){
  var b=document.getElementById("checkUpdateBtn");
  if(b)b.onclick=function(){alert("网页版打开就是最新版，不用手动更新。")};
  var v=document.getElementById("versionText");
  if(v)v.textContent="足迹地图 网页版";
});
</script>
</body>'''
s=s.replace("</body>",inject,1)
open(p,"w",encoding="utf-8").write(s)
print("web-dist built")
PY
du -sh "$OUT"
ls "$OUT"