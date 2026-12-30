# 足迹地图账号/同步/好友后端

单文件纯标准库 Python 服务，数据只存 miaomiao 自己的 ECS。

## 部署现状（2026-12-28）
- ECS `~/footprint-account/server.py`，systemd 服务 `footprint-account`，监听 127.0.0.1:18081
- Tailscale Funnel 路径 `/api` → 18081，公网 `https://miaomiao-ecs.tail28f3b2.ts.net/api/...`
- 更新源 `/` → 18080 静态服务，未受影响
- 数据 `~/footprint-account/data.db`（SQLite：账号、token 哈希、同步数据、好友关系）
- 发信配置 `~/footprint-account/config.json`（SMTP，见 config.example.json；未配置时 /code 返回 503 明确提示）

## 接口
- POST /api/code {email}：6 位验证码，10 分钟过期，60 秒限频、每邮箱每小时 5 次、每 IP 每小时 20 次
- POST /api/login {email,code}：建账号/登录，返回 token（90 天，服务端只存哈希）
- POST /api/logout、GET /api/me
- GET /api/sync/pull、POST /api/sync/push {baseVersion,data}：版本号冲突返回 409+服务器数据，App 端合并（记录按 id 取新、删除墓碑、轨迹去重）后重试
- 好友：POST /api/friends/search|request|respond|remove、GET /api/friends/list、GET /api/friends/feed（仅互加好友且对方开启分享时返回其打卡记录+照片，不含轨迹）
- POST /api/settings {shareWithFriends}：自己的足迹是否对好友公开（默认开）

## 服务器过期/迁移
- ECS 到期（2027-03-20）后：App 本地照常使用，登录/同步/好友提示连不上；本地记录不丢。App 内「导出备份文件」不依赖服务器，可随时导出/导入。
- 迁移：把 `~/footprint-account/` 整个目录（server.py+data.db+config.json）拷到新服务器，`PORT=18081 python3 server.py`（或照 footprint-account.service 建 systemd），再把新地址的 HTTPS 入口指向它；App 里改 `API_BASE`（index.html 账号模块）发一版，或让新入口沿用旧域名/Funnel 名称则 App 无需改。
- 更新源同理：`~/footprint-update/` 静态目录可整体搬走，App 已预留备用更新地址位。

## 发信通道
ECS 25 端口被封、无现成 SMTP 账号。需在 config.json 填一个 SMTP 账号（推荐 QQ 邮箱：设置→账号→开启 POP3/SMTP 服务→生成授权码，授权码填 password，不是 QQ 密码），重启 `sudo systemctl restart footprint-account` 即生效。465/587 出站已验证可达。
