# 足迹地图 Footprint Map

记录你去过的地方：在昼夜 3D 地球上打卡拍照、点亮迷雾、记录后台轨迹，
连续放大进入 3D 街道，继续缩小还能漫游太阳系。

当前版本：**v1.52**（Android + 网页/PWA 共用同一套前端）

## 功能

- 🌍 **昼夜 3D 地球**：真实昼夜交界、夜晚城市灯光、云层、地名标签，
  连续捏合缩放进入矢量 3D 街道（建筑、街名、POI），再缩小回到地球
- 📸 **位置打卡**：多图打卡、手动选位置、照片钉在地球与街道上，
  心情/标签/天气自动记录，全球地点搜索
- 🌫️ **迷雾探索**：去过的地方自动点亮，探索度直接显示在地图上
- 🛰️ **后台轨迹**（Android）：关掉 App 也能记录（前台服务），
  轨迹纠偏、热力图、到达纸飞机回放
- ☀️ **太阳系漫游**：缩小地球进入太阳系，太阳居中，
  每颗行星可捏合推近、居中旋转，真实星表星座与银河
- 👥 **账号与好友**（可选服务端）：邮箱验证码登录、跨设备同步、
  好友互看足迹照片；不部署服务端也能本地使用全部打卡功能
- ⬇️ **离线与导入导出**：离线地图包（矢量瓦片）、GPX/KML 导入导出、
  相册批量导入（EXIF 定位）、数据备份导出/导入
- 🎞️ **回忆**：那年今天、旅行相册、年度报告、旅行 Reels、回收站

## 快速开始

### Android

需要 JDK 17 + Android SDK（build-tools 34）。本项目无 Gradle，手动打包：

```bash
bash build.sh
```

- 包名 `com.miaomiao.footprint`，minSdk 26 / targetSdk 34
- `build.sh` 会在项目根目录生成/使用 `debug.keystore` 签名
  （**切勿把 keystore 提交到仓库**，`.gitignore` 已排除）
- 换正式签名时注意：签名变化会被 Android 视为不同应用，
  先用 App 内导出备份再卸载重装

### 网页 / PWA

```bash
bash build-web.sh   # 产物 web-dist/，任意静态托管即可
```

手机浏览器打开后「添加到主屏幕」即可当 App 用；
与 Android 共用同一邮箱账号同步数据（后台轨迹记录为 Android 专属）。

### 服务端（可选）

`server/` 是纯 Python 标准库 + SQLite 的账号/同步/好友服务，无第三方依赖：

```bash
cp server/config.example.json server/config.json  # 填自己的 SMTP
python3 server/server.py
```

`server/config.json` 与 `server/data.db` 已被 `.gitignore` 排除，不要提交。

## 目录结构

```
app/src/main/
  assets/index.html        # 全部前端逻辑（地球/街道/太阳系/打卡 UI）
  assets/earth-data.js     # 地球贴图数据
  assets/planet-data.js    # 行星贴图数据
  assets/sky-data.js       # 星表/星座数据
  assets/labels-data.js    # 地名标签数据
  java/com/miaomiao/footprint/   # Android 原生层（定位/后台服务/更新）
server/                    # 可选账号同步服务端
build.sh / build-web.sh    # Android / 网页构建脚本
```

## 二次开发说明

- 应用内更新与账号服务地址写在代码中（`API_BASE`、`version.json` 地址），
  Fork 后请换成你自己的服务器，或直接去掉更新检查走本地使用
- 地图瓦片/搜索/天气等在线服务在国内可达性不一，代码里做了多源竞速与自动换源，
  二次开发可按地区替换瓦片源

## 数据与致谢

- 地图数据 © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors
- 卫星影像 Esri；矢量瓦片 VersaTiles / Shortbread
- 行星与地球贴图 [Solar System Scope](https://www.solarsystemscope.com/textures/)（CC BY 4.0）
- 渲染：Three.js、MapLibre GL JS、Leaflet

## 隐私

足迹、照片与轨迹默认只存在你的设备本地；
只有你主动登录并同步时，数据才会发到你配置的服务端。
好友只能看到你公开的足迹照片，看不到轨迹。

## v1.53
- 轨迹自己修改：按天编辑，拖动改位置、删点、补点、改时间、删一段/整天、撤销；删除同步防复活。
