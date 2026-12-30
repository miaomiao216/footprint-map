# 足迹地图 Footprint Map

记录你去过的地方：3D 地球上打卡拍照、迷雾点亮、后台轨迹、太阳系漫游。

## 功能
- 🌍 昼夜 3D 地球，连续缩放进 3D 街道（矢量底图）
- 📸 位置打卡 + 多图，照片钉在地球上
- 🌫️ 迷雾探索：去过的地方自动点亮
- 🛰️ 后台轨迹记录（Android 前台服务）
- ☀️ 缩小进入太阳系，行星可捏合推近旋转
- 👥 邮箱登录同步、好友互看足迹（需自建服务端）
- ⬇️ 离线地图包、GPX/KML 导入导出、旅行相册

## 构建（Android）
需要 JDK 17 + Android SDK（build-tools 34）。无 Gradle，手动打包：
```bash
# 准备自己的签名 keystore 放项目根目录命名 debug.keystore（勿提交到仓库）
bash build.sh
```
包名 `com.miaomiao.footprint`，minSdk 26 / targetSdk 34。

## 网页版
```bash
bash build-web.sh   # 产物 web-dist/，静态托管即可
```

## 服务端（可选）
`server/` 是纯 Python 标准库 + SQLite 的账号/同步/好友服务，
复制 `server/config.example.json` 为 `config.json` 填自己的 SMTP 后运行。
不部署服务端也能本地使用全部打卡功能。

## 说明
- 地图数据 © OpenStreetMap contributors；卫星影像 Esri；行星贴图 Solar System Scope (CC BY 4.0)
- 应用内更新与账号服务地址在代码中，二次开发请换成自己的服务器
