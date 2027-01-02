# 足迹地图（安卓 APK）

原生 WebView 壳 + Leaflet 世界地图（OSM 瓦片）。功能：实时定位蓝点、
当前位置打卡上传照片、点地图任意处添加、中心针拖地图选位置、
搜地名（Nominatim）选点、已有记录改位置/编辑/删除、记录列表时间线。
数据存手机本地 localStorage（照片压缩长边≤1200px JPEG base64）。

- 包名：com.miaomiao.footprint，versionCode 61 / versionName 1.60
- 下载安装：到本仓库 Releases 页面下载最新 APK（footprint-map-v1.60.apk），在安卓手机上打开安装；国内直连慢时可用加速链接 https://gh-proxy.com/https://github.com/miaomiao216/footprint-map/releases/download/v1.60/footprint-map-v1.60.apk；如提示未知来源，允许浏览器/文件管理器安装即可。已装旧版可直接覆盖安装，数据保留
- minSdk 26，targetSdk 34，debug 签名
- 重新打包：`./build.sh`（依赖 ~/workspace/tools/jdk17 与 android-sdk）
- 源码：app/src/main/（MainActivity.java + assets/index.html + Leaflet）


## 发布流程（每版必做）

> 用户 2027-01-02 定：**以后每个版本更新都带对应版本的 APK**。没发对应 APK 的版本不算发布完成。

1. 改 `build.sh` 版本号打包，APK 存 `releases/footprint-<versionCode>.apk` 并核 SHA256/签名；同步 `~/workspace/your_files/足迹地图.apk`。
2. 发布应用内更新（ECS `version.json`，能走增量补丁就走增量），远程哈希核对一致后才切版本。
3. 同步源码到 GitHub 干净副本并推送；绝不提交 `.gh-config/`、keystore、`server/config.json`、`data.db`、缓存、竞品方案文件。
4. **发 GitHub Release**：tag `v<versionName>`，资产 `footprint-map-v<versionName>.apk`，必须是与应用内更新同一份 APK（SHA256 一致）。用 `tools/release-github.sh <versionName> <versionCode> <apk路径>`，脚本会校验版本号、上传并核对远程资产 digest。
5. README：顶部当前版本号/下载文件名更新，新版本记录用 `<details>` 折叠加到版本记录最上面（每个版本都折叠，点标题展开）。
6. 收尾核对：Release 下载链接可达、远程资产哈希一致、仓库远程树无密钥/配置/缓存文件，再向用户报告版本号与 Release 链接。

## 版本记录（点标题展开）

<!-- 维护约定：每个版本都用 details 标签折叠，包括最新版；发新版时把新版本折叠块加到最上面，版本按新到旧排列，不要平铺长文。 -->

<details>
<summary><b>v1.60 (versionCode 61) 保存不了足迹修复：原生耐久存储</b></summary>

- 根因：保存仍只靠 WebView 存储。IndexedDB 没就绪/打开失败时，旧版回退写 localStorage 全量记录，含照片必超配额，saveAll 返回失败、保存被整条挡住；IDB 异步写没提交就被杀也会丢；保存链抛错还会把 _saving 卡死，再点保存毫无反应
- 修复：新增原生 AndroidStore 桥，打卡日志同步写应用文件目录（fsync+原子改名），落盘才算保存成功，不受 localStorage 配额与 IDB 状态影响；全量快照后台写原生文件，启动与 IDB/日志合并；IDB 未就绪时日志已落盘即放行保存并后台重试 IDB；保存全链 try/catch，异常重置状态并提示，界面刷新出错不再误报没保存
- 本版 APK 同步发到 GitHub Releases（footprint-map-v1.60.apk）；1.59 用户走增量补丁
- 定版地球/街道/打卡面板样式与保存回地球未动；无真机验证

</details>

<details>
<summary><b>v1.59 (versionCode 60) 更新下载修复：加速源优先 + 慢源自动切换</b></summary>

- 根因：增量补丁是 1.58 客户端才有的功能，从 1.57 及更早升级仍走旧客户端全量下载；2027-01-02 从国内 ECS 实测三条全量线——GitHub 直连约 25KB/s、临时镜像 0（连不上）、ECS+Funnel 约 20KB/s，33MB 要近半小时且易超时，表现为“连下载安装都不行”。签名无问题（v2/v3 同一 debug 证书）
- 修复：version.json 全量源改为加速镜像（gh-proxy）优先、GitHub 直连与 ECS 备用，移除已失效的临时镜像；客户端新增慢源自动切换（开下 12 秒平均低于 60KB/s 且有备用源时自动换源，.part 断点保留）、连接/读超时缩短、进度显示当前源、多基底增量补丁（patches 数组）
- 本版 APK 同步发到 GitHub Releases（footprint-map-v1.60.apk）；1.58 用户走约 33KB 增量补丁，1.57 及更早走加速源全量
- 定版地球/街道/打卡未动；无真机验证

</details>

<details>
<summary><b>v1.58 (versionCode 59) 更新提速：增量更新 + 断点续传</b></summary>

- 根因：APK 33MB 不大，慢在出口——ECS 只有 2Mbps 且经 Tailscale Funnel 中继，实测约 20KB/s，全量要下近半小时；旧更新服务器不支持 Range，断了只能从头下
- 增量更新：以已安装旧 APK 为基底的补丁（tools/make_patch.py 生成、Java PatchUtil 应用），双重 SHA256 校验，失败自动回退全量；v1.57→v1.58 补丁仅约 32KB，几秒完成
- 断点续传：更新服务器换 server/update_server.py（支持 Range/206）；客户端全量下载保留 .part 续传、自动重试、多地址依次尝试、下载完校验 SHA256、可取消保留进度、显示 MB 与速度
- 本版 APK 同步发到 GitHub Releases（footprint-map-v1.58.apk）；以后每版都带对应版本 APK，见上方发布流程
- 定版地球/街道/打卡未动；无真机验证

</details>

<details>
<summary><b>v1.57 (versionCode 58) 打卡图片上传修复（全流程审计）</b></summary>

- 用户报打卡图片上传不了、打卡整体问题很大。审计根因链：①选图走 WebView 文件选择器，网页 createImageBitmap 全尺寸解码原图再 canvas 压缩，5000 万像素位图约 200MB，地球纹理常驻时爆内存/被系统回收；②选图期间 Activity 被回收，回来 onActivityResult 结果因 fileCallback 已丢而被丢弃；③打卡草稿不落盘，面板被关/进程被杀照片全没；④localStorage 全量镜像（含照片）占满小空间配额，打卡日志写不进去；⑤保存失败时记录已进内存但 pending.id 为空，再点保存重复新建；⑥同步全量推送带照片却只有 20 秒超时，照片永远同步不上去；⑦拍照 chooser 转发不传 URI 授权、每次选图留空相册条目；⑧缓存位置打卡不随真实定位纠正
- 修复：原生选图（AndroidPhoto 桥）采样解码（ImageDecoder 含 HEIC）缩 1200 长边 JPEG 压缩回网页，结果先写队列文件、网页 ack 才删，页面重建后补送；相机包逐个 grantUriPermission，取消/选相册删空条目，拍照 IS_PENDING 收尾；打卡草稿自动落 IndexedDB（选图前/加图/改标题备注/退后台），启动 48 小时内自动恢复面板；网页压缩解码先缩 1600 宽+超时兜底+成功失败如实计数；保存先定 id 幂等、失败不重复；IDB 就绪后不再写 LS 全量镜像、释放配额，日志逐级兜底（整条→封面→文字）；同步 pull 60s/push 180s 超时；缓存位置打卡真实定位回来自动纠正
- 定版地球/街道/打卡面板样式与保存回地球未动；无真机验证，需用户实测选图/拍照/杀进程恢复/退出重进

</details>

<details>
<summary><b>v1.56 (versionCode 57) 体验优化 1-6</b></summary>

- 秒定位（恢复上次位置先显示）、打卡自动识别地点+天气一键保存、城市旅行相册、离线打卡联网自动同步、轨迹自动去漂移点、搜索地点路线规划。用户选做 1-6，7 年度分享图/8 到达提醒不做

</details>

<details>
<summary><b>v1.55 (versionCode 56) 打卡丢失紧急修</b></summary>

- 用户报打卡后第二次进软件打卡没了。根因组合：①保存只排 300ms 防抖写 IndexedDB，打完卡马上退软件/被系统回收，定时器没跑到就丢；②IDB 迁移后把 localStorage 清空，启动 records 为空全靠 IDB 异步加载，IDB 打开超时只有 3 秒，大库/主线程忙时误判不可用，那一轮打卡不见；③同步在启动 2.5 秒就跑，可能在 IDB 加载完之前把不全的数据推上服务器覆盖
- 修复：打卡日志（write-ahead journal）每次保存同步把最近改动的记录写 localStorage，启动先合并日志+LS 镜像，杀进程也不丢；记录保存立即写 IDB（轨迹仍防抖）；退后台/关页面（visibilitychange/pagehide/原生 onPause）强制落盘；IDB 打开超时 3s→10s、打不开重试两次；同步闸门：IDB 未就绪不许同步推送；applyData 防覆盖：incoming 缺本地记录且不在删除名单一律保留，任何一路数据不全都冲不掉刚打的卡；不再清空 LS，留镜像作第二备份（合并按 updatedAt 取新、删除名单过滤，过期镜像安全）
- 恢复：已打的卡若曾同步上服务器或还在 IDB/回收站，更新后启动合并会自动回来；若当时没落盘也没同步上，无法找回，需重新打卡
- 定版地球/街道/打卡流程未动；验证：内嵌 JS node --check、Node 模拟日志恢复/杀进程恢复/applyData 防冲/删除不复活/merge union 全过；无真机验证

</details>

<details>
<summary><b>v1.54 (versionCode 55) 足迹星图：城市点亮 + 区县马赛克 + 探索面板 + 平滑定位</b></summary>

- 灰色迷雾改行政区点亮（自创「足迹星图」表达，借点亮原理不抄布局配色）：去过的城市整块青色光晕、带照片打卡的城市核心转暖金（照片点亮 ✦N）、未去暗蓝灰；城市名+白点（金点=有照片）；放大到城市级区县像马赛克逐块点亮（角落），街道级自动变淡不挡路；旧灰雾只在街道级(z>=12)保留细挖洞
- 数据：assets/city-data.js（约9.7MB，懒加载）= DataV 中国地级市370+区县2840（GCJ-02 迭代反算 WGS-84）+ Natural Earth 全球一级行政区4524（public domain）；生成脚本 tools/build-city-data.py（Douglas-Peucker 简化）；轨迹/打卡/当前位置落入即自动点亮（网格索引+射线法判定，Node 模拟重庆/武汉/广州/北京/东京/纽约等命中正确，区县如渝中区/江岸区正确）
- 三视图同步：平面图 Leaflet 多边形层（视口裁剪）、地球等距圆柱贴图层（4096 canvas 绘城市+白点贴球面）、3D街道 MapLibre GeoJSON fill/line 层（缩放插值透明度）；迷雾开关改点亮层开关
- 底部星图卡（深空玻璃、可收起）：世界/城市/角落/地点/轨迹 km；顶部胶囊「✦ 正在点亮 · X市 · 探索 x.x%（角落 a/b）」，百分比为已点亮区县面积占比
- 探索面板（星图卡 📊 探索）：全部探索面积 km²、Top 排行、城市卡片（百分比圆环/角落数/已点亮区县名/首次点亮日期）、最新点亮、按年时间线
- 平滑定位（修图标停滞后跳变）：真实定位只更新目标，显示位置 rAF 逐帧向速度预测位置插值靠拢（预测外推上限2.5秒衰减、大跳变>600m吸附）；watchPosition maximumAge 5000→0 不吃缓存；方向锥箭头按 heading/速度方向平滑旋转，平面/街道/地球三处共用显示位置；街道标记签名不再含定位坐标（免每跳重建全部标记）。Node 模拟：2秒一跳20米时单帧最大跳变约1米
- 自研改进（不等用户提）：①新点亮庆祝（新城市/新角落 toast+星图卡/胶囊脉冲，首次计算不刷屏）②下一个角落推荐（探索面板顶部：离你最近的未点亮区县+距离）③定位精度圈分级（绿≤20m/黄≤60m/红>60m，精度差>120m 提醒到开阔处）④省电定位（静止90秒停高频 watch 改30秒一查，动了/回前台自动恢复；后台轨迹走原生服务不受影响）
- 定版地球/街道/打卡未动；内嵌 JS node --check 通过；无真机验证，点亮观感/定位跟随手感需用户实测
- 用户选做自研1+3：新城市点亮动画+到达卡片（星芒光晕/城市名/起始区县/探索进度条，5.2秒自动收起可点关）；轨迹回放跟随镜头（朝向四元数平滑插值+看向前方，不再逐帧硬转）+速度曲线（每段真实平均速度曲线、当前段高亮、进度线、当前 km/h）。自研2（内存相关）按用户要求不做

</details>

<details>
<summary><b>v1.53 (versionCode 54)</b></summary>

- 轨迹自己修改：列表→足迹工具→✏️ 修改轨迹，按天在平面图编辑（日期选择/前后跳有轨迹日）；点选轨迹点后拖动红点改位置、删此点、改时间（datetime）；补点模式点地图加新点（时间接选中点/当天最后一点之后）；删一段（点起点再点终点）、删这一天整段；撤销栈 20 步（本次打开内）
- 同步防复活：删除/改时间旧 ts 写进 trackFix.removedTs 并刷新 at，mergeData 以较新为准；撤销以更新 at+修正名单覆盖已同步删除，补点/改时间产生的新 ts 撤销时也进名单；原生后台轨迹合并与 GPX/KML 导入同样过滤 removedTs
- 手动改过的点标记第 4 位=2；编辑后尽快同步（不等轨迹 5 分钟攒批）；定版地球/街道/打卡未动；无真机验证

</details>

<details>
<summary><b>v1.52 (versionCode 53) 新地区地图空白紧急修</b></summary>

- 用户到湖北地图显示不出来，问是不是资源没下。根因：不是没下资源，是新地区无本地缓存、瓦片全靠网络实时下，而矢量/卫星/地形都是单源，源慢/连不上时等满7秒重试同一源，失败静默返回空片且 MapLibre 不会自己重请求，整屏一直白
- 多源竞速：矢量 VersaTiles 主源+同 Shortbread 架构镜像 tiles.cartopolis.org（实测武汉 z12/z14 两源均200、CORS*），卫星 Esri server/services 双主机，地形 S3 双主机；主源2.5秒没回来备用源并行加入谁先成功用谁，主源直接失败立刻切备用，整轮失败再竞速一轮；地球预取与离线包下载同走竞速
- 加载状态+自动重试：瓦片失败计数，连续失败且近期无成功时街道页显示「地图加载慢，正在换源重试…（不是没资源，是瓦片源慢）」，并按5/9/15/25/40秒退避自动 reload 矢量/卫星源（最多5次，成功清零）；平面图街道/卫星源切换阈值8次错误降到4次
- 到新城市自动提示离线包：进街道/瓦片连续失败时，若当前城市无离线包覆盖，底部横幅提示下载（点开直达离线包并预填城市），同城24小时只提示一次
- 定版设计/打卡未动。验证：内嵌JS node --check；Node模拟竞速（主源慢6秒→2.8秒备用胜出、主源挂→0.4秒切换、全挂正确拒绝）；武汉瓦片两源实测200；同签名v2/v3、aapt2 53/1.52。无真机验证，需用户在湖北更新后实测进街道出图与提示

</details>

<details>
<summary><b>v1.48 (versionCode 49) 太阳系行星放大交互修复（定版/打卡不动）</b></summary>

- 用户报有些星球放不大。根因不在最小距离本身（原 size×1.45 本可填满屏），在锁定环节：锁定门槛太阳系呈现度>0.8 且手指中心须在行星约90px内，小行星全景里极小、手指稍偏就锁不上，且越捏合呈现度越低永远补锁不上；大太阳屏幕半径还会抢走贴近它的水星；双击只推近到当前距离40%要连双击多次，且双击动画结束会清掉锁定归位
- 修复：锁定门槛降至呈现度>0.35、捕获半径放大到 max(170px, 短边40%)、按中心距离取最近天体；每颗天体统一 lockMinDist 按半径适配（半径×1.45 占屏高约1.66倍，土星×2.0 保环面占屏高约1.2倍，地球0.85长回定版球），特写距离按半径×6（月球不再用写死的0.3）；双击一次推近到填满屏、动画跟随公转位置、结束不解锁；捏合中途不掉回地球缩放
- 验证：Node 抽取真实 solarPinch/nearestPlanetAt 模拟太阳+八大行星+月球（手指偏移60px）逐颗推近：全部到达各自最小距离、占屏高1.21~1.66倍（地球长回定版球2.84）、目标点精确居中、特写成立，反向缩放回全景解锁且目标点回原点附近；贴近太阳时最近天体正确选水星。内嵌 JS node --check 通过
- 未真机验证：各行星推近手感与表面观感需用户更新后实测

</details>

<details>
<summary><b>v1.46 (versionCode 47) 太阳系震撼观赏层（主体仍是定位打卡，默认地球不变）</b></summary>

- 推近行星居中旋转：特写时目标点精确=行星中心（行星固定屏幕正中间），单指拖动像地球那样旋转行星（土星环同步），自转增量叠加不覆盖手动角度；推近途中平滑吸附居中；全景太阳主角居正中间（拉到全景自动回正，中距离仍可平移）
- 标签/星座淡出：行星名标签随距离缩放、推近淡出不遮挡（标题栏已有行星名）；星座连线推近淡出，只在太阳系全景/星空模式完整显示
- 真实光照：行星专用光照层（layer1），只受太阳点光源+0.13 微环境光，自发光 0.42→0.07，不再被地球平行光冲白；晨昏交界真实。贴图升：太阳/水/火/木/土/月 4096 宽、金星云层/天/海 2048（Solar System Scope，CC BY 4.0），轻对比/饱和/锐化，planet-data.js 12.9MB 懒加载，低端机（deviceMemory/hardwareConcurrency≤4）自动降采样 2048 防显存爆；APK 14MB
- 震撼层：大太阳（半径1.55→1.85）+日冕粒子2600+多层辉光、行星大气菲涅尔边缘光、轨道微光、小行星带（火木之间2600散点）+柯伊伯带（2000）、地球主角标识（🌍我的足迹标签+橙粉光环+轨道足迹弧线拖尾）
- 真实星空：d3-celestial 星表（BSD-3，Hipparcos/HYG 5044星 mag≤6，星等定大小、B-V定颜色、柔和辉光shader）+88星座真实连线（细淡，rank1稍亮）+主要星座中文名，sky-data.js 140KB 懒加载；银河带按真实银道面星尘15000（银心暖光+暗尘带）+真实星云位置辉光（猎户/礁湖/昴/船底等）
- 控制：⚙️面板太阳系名称/轨道开关、公转倍速 暂停/1×/4×/16×（太阳系时钟累积，地球/行星/月球/小行星带同步）
- 性能：太阳系静止约30fps降帧（交互拉满，降帧不触发自适应降级）、远景LOD隐藏大气层/日冕粒子、退出遍历dispose并清行星贴图缓存（防复用已释放纹理）；星点为单draw-call shader点云，不用穹顶全景图（保真实星位/星等）
- 验证：内嵌JS node --check、sky-data 数据核对（5044星/89星座特征）、居中/淡出公式数值模拟；无真机验证，观感手感需用户实测
- 打卡修复（用户报 v1.45 点打卡没反应）：根因是 v1.38 智能标签包装层复用了变量名 _origOpenEditorSheet，覆盖选点包装层的原函数引用，openEditorSheet 包装层调用自己无限递归（Maximum call stack），编辑面板永远打不开；与太阳系改动无关。改名 _origOpenEditorSheetTag 修复。jsdom 全流程模拟验证：有定位点打卡→面板打开→选图→保存→记录落盘（1图）；无定位点打卡→选点条→就这里→面板→选图→保存，均无 JS 错误

</details>

<details>
<summary><b>v1.45 (versionCode 46) 太阳系真实贴图/平移/推近行星</b></summary>

- 行星太假修复：太阳/水金火木土天海/月球换 Solar System Scope 2K 真实贴图（CC BY 4.0，与地球贴图同源），降采样 1024x512 JPEG q72 内嵌 assets/planet-data.js（573KB，懒加载，失败退回程序化纹理）；土星环用真实环带 alpha 贴图（UV 按半径重映射）；太阳多层日冕辉光（推近自动收敛+呼吸）；行星自发光贴图保底，背阳面朝向相机也看得清表面
- 太阳系拖动平移：相机改目标点+距离模型（地球模式目标=原点，旧行为不变），太阳系里单指拖动平移看不同区域
- 双指连续推近行星（不做点击跳转）：捏合放大时朝手指中心最近的行星连续推近，目标点被行星吸引，放大到占满屏看清表面；反向捏合连续退回太阳系全景并自动回正，再捏合回地球；推近地球时地球从轨道小球连续长回定版大地球。双击同样朝该处推近，返回键先退全景再回地球，定位按钮回地球
- 星座/星空补全：星座不见根因是星层随拉远放大到相机 far=100 之外被裁剪——far 随距离动态放大、星层缩放封顶、星座标签反缩放；太阳系视图星座+银河自动可见（银河带 9000 星尘+星云辉光+背景星加密至 6500，暖/冷星色）
- 标题栏：太阳系视图显示「☀️ 太阳系」、推近显示行星名、地月之间显示「🌍 地球与月球」，不再显示地球上的国家名；城市探索度在太阳系隐藏；国家/城市标注在太阳系隐藏
- 验证：内嵌 JS node --check；Node 模拟捏合推近木星（距离 40→0.9、目标点精确落到行星、占屏高 1.66 倍）与退回全景（解锁、目标回原点）全过；无真机/无头 WebGL 渲染验证，观感与手感需用户实测

</details>

<details>
<summary><b>v1.40 (versionCode 41) 极光预报/照片修复</b></summary>

- 地球极光预报：NOAA SWPC OVATION 免费源概率网格绿色叠加地球，显示全球最高概率+你所在位置概率+Kp 指数，30分钟缓存；⚙️开关+地球玩法组入口。实测接口 200/CORS*
- 照片修复增强：详情页入口，本地 canvas 自动色阶（1%/99%）+暗部提亮+增艳+锐化，前后对比预览，存为新照片（默认不覆盖）或确认后替换原图；不上传
- 实测：合成暗照片均值 74.5→160.5 提亮、极光概率就近/经度环绕取值正确
- 发布 version.json=41/1.40，网页版同步。以上五版均未真机验证，需用户更新实测

</details>

<details>
<summary><b>v1.39 (versionCode 40) 星空模式/心情标签</b></summary>

- 地球星空模式：11 个星座（北斗七星/仙后/猎户/天鹅/天琴/天蝎/狮子/金牛/双子/飞马/南十字）亮星连线+中文名叠加天球，⚙️开关+地球玩法组入口，位置近似如实说明
- 打卡心情：编辑器单选（开心/治愈/震撼/平静/热血/感动/疲惫）存 record.mood，详情显示、搜索可搜、心情统计（分享组）
- 发布 version.json=40/1.39，网页版同步

</details>

<details>
<summary><b>v1.38 (versionCode 39) 回放倍速/智能标签/真实云层</b></summary>

- 足迹回放：播放条加倍速（0.5/1/2/4×）与视角（跟随/全景/近景）切换
- 照片智能标签：编辑器多选标签（美食/风景/人物/城市/自然/建筑/夜景/动物），本地颜色分析自动建议（不准如实标注、手动为准）；详情显示、搜索可搜、标签统计（足迹工具组，点标签搜足迹）
- 地球真实云层：NASA GIBS MODIS Aqua 昨日真彩色卫星图，本地提取白色云部叠加（雪原偏白如实说明），⚙️面板开关+地球玩法组入口；失败保留原装饰云层。实测 GIBS WMS 200/CORS*，Aqua 图层有数据（Terra/VIIRS 当日黑图）
- 发布 version.json=39/1.38，网页版同步

</details>

<details>
<summary><b>v1.37 (versionCode 38) 天气墙/探索度/昼夜快放 + 界面分组</b></summary>

- 界面整理（用户要求不臃肿）：「更多功能」分组折叠——⭐常用置顶（搜足迹/相册导入/城市天气墙）默认展开，🧭足迹工具/🎁分享/👥好友/🌍地球玩法默认折叠，展开状态持久化；只整理外层，按钮 id 与旧逻辑不动，主设计不动
- 城市天气墙：去过城市（记录+到达站去重，≤24）实时天气卡片墙，Open-Meteo 多地点一次请求+30分钟缓存，点城市飞地球
- 陌生城市探索度常驻地球标题栏（无开关）：当前城市中心10km内1km网格落点占比，自动更新（15秒+定位）
- 地球昼夜快放：⚙️面板倍速 1×/4×/16×，拖滑杆看日出日落流动；地球玩法组一键打开播放
- 实测：探索度纯函数、Open-Meteo 多地点接口 200；发布 version.json=38/1.37，网页版同步

</details>

<details>
<summary><b>v1.36 (versionCode 37) 轨迹纠偏</b></summary>

- 入口：列表「更多功能」→🧭 轨迹纠偏（预览前后对比图+里程/点亮面积前后，确认才保存，原始轨迹备份可恢复）
- 算法 correctTrackPoints：异常跳点剔除（来回尖刺：去回程远且快、直达远小于绕行）、静止漂移收敛（小圈来回飘净位移小→中位点）、平滑（向邻点中点轻靠上限15m，转弯>55°保留不抹）
- 实时纠偏：ingestTrackPoint 疑似跳点挂起等下一点确认（回来丢弃/继续远离保留，挂起点持久化）、静止小圈漂移不记、直行轻平滑上一点；前台 watchPosition 与后台原生合并都走它（历史批次只纠偏新点本身）
- 点亮面积/里程/到达/迷雾读的 track 即纠偏后轨迹，自动按纠偏后计算；纠偏点带标记+删除名单 trackFix 随同步/备份/IDB 走，合并以较新纠偏版本为准，防旧跳点同步复活，恢复原始写入更新空名单同样覆盖
- 实测：合成飘移轨迹（5km跳点精确剔除、里程12.3km→2.1km、静止收敛、抖动平滑、高速直行/飞行不误删）；实时挂起确认/丢弃、静止抑制、合并防复活/恢复覆盖 Node 验证全过
- 发布：150KB 分片哈希核对 version.json=37/1.36；网页版同步。未真机验证预览观感

</details>

<details>
<summary><b>v1.35 (versionCode 36)</b></summary>

- 搜我的足迹（列表「更多功能」）：关键词（标题/备注/城市）+ 城市 + 年份筛选，点结果飞到地球该点弹卡片；城市按本地地名数据最近城市判定（约130km内）
- 相册批量导入：多选照片读 EXIF 定位/拍摄时间（自实现 JPEG APP1/TIFF 解析，无第三方库）自动生成足迹，同地点300m内+2小时内合成一条多图，去重（文件名+大小+时间指纹/同时间近距离），无定位可勾选用当前位置或跳过，带进度与结果汇总
- 天气与日出日落：Open-Meteo 免费无 key；打卡保存后自动记录当天天气（近7天 forecast 逐小时取打卡时刻， 更早用 archive 历史），详情显示天气/温度/日出日落，旧记录打开详情自动补查；列表「当前天气」看当前位置
- 好友排行榜：服务端新增 GET /friends/rank，只汇总自己+好友（关分享的好友不出现，与 feed 同隐私规则），点亮面积/城市数/打卡数/照片数；服务端内嵌与 App 同源城市坐标算城市数，不返回轨迹/照片。已部署 ECS 并重启 footprint-account（旧版备份 server.py.bak-1.34）
- 实测：合成 EXIF JPEG 解析经纬度/时间正确、筛选逻辑、Open-Meteo forecast+archive 接口 200、本地服务端种子数据验证排行榜隐私（关分享/非好友不出现、未登录401）
- 限制：EXIF 只解析 JPEG（HEIC/PNG 无定位时走当前位置/跳过）；天气需联网；未真机验证

</details>

<details>
<summary><b>v1.34 (versionCode 35) 离线地图包</b></summary>

- 入口：列表页「🎁 更多功能」→「⬇ 离线地图包」；设计未动
- 选城市下载：常用城市列表（本地地名数据中国城市301个，按重要度排序）+ 搜索 + 当前位置周边；范围可选周边 10/15/25km，每包显示预估大小（实测校准：10km 约9MB/142块、15km 约20MB/327块、25km 约51MB/838块，实际随城市密度浮动）
- 包内容：VersaTiles/OSM 矢量瓦片 z10~14（街道/建筑/地名/POI 标注，默认不含卫星图）+ 基础字体范围；中文标注走系统字体（localIdeographFontFamily）免下字体包。下载 4 并发限速、失败重试一次、进度条+取消（已下保留续下）、存储空间检查（navigator.storage.estimate）、已下载管理+删除（只删本包独占瓦片，共享瓦片保留）
- 存储：IndexedDB footprint-tiles/tiles，键 z/x/y；包元数据 localStorage footprint_offline_packs_v1
- 离线渲染：MapLibre 自定义协议 offline:// 先查本地瓦片、没有再走网络（在线观感不变）；断网自动显示矢量底图层（土地/水系/绿地/道路，浅色）+ 3D 建筑 + 标注换深字白描边，联网自动切回卫星底图+白字标注。卫星影像/地形离线没有（如实说明）；平面图（Leaflet 栅格）离线仍无瓦片，离线看街景走地球放大进 3D 街道
- 网页版同步部署（同一 index.html）：浏览器 IndexedDB 存包，iOS Safari 存储可能被系统回收、配额更小，限制如实说明
- 验证：JS node --check；Node 实测小包（半径4km 46块 2.2MB 0失败约4秒）下载+瓦片解码图层齐全（buildings/streets/place_labels 等）；字体范围 200；apksigner v2/v3、aapt2 35/1.34；150KB 分片上传服务器拼装 SHA256 一致（66fc3df2…17ae）后更新 version.json=35/1.34，ECS 本地 APK 200 全量；网页版 index.html+sw.js 分片哈希核对部署，ECS 本地 /web/ 200、两服务 active
- 未真机验证：断网实际渲染观感、IndexedDB 在用户 WebView 存包/读包、下载速度需用户实测（下完开飞行模式进街景看）

</details>

<details>
<summary><b>v1.33 (versionCode 34)</b></summary>

- 新功能（设计未动，入口在列表页「🎁 更多功能」+ 详情页「🖼 海报」；离线地图包用户选先不做）
- 照片存大空间 IndexedDB（footprint-db/kv/data）：启动异步迁移——与内存合并后写入并回读核对条数，核对过才切换并清空 localStorage 里的 records/track 腾空间；打开/写入/回读任一失败都不切换、老数据原样继续 localStorage；运行期写失败回退 localStorage 并提示。同步/备份格式不变（records+track+deletedIds，照片仍 base64 字符串）。列表页显示存储状态。注意：file:// WebView 若拦截 IndexedDB 会自动回退小空间，需真机确认是否生效（看列表页存储状态文案）
- 年度足迹报告：当年（无数据取最近有数据年）城市数（本地地名数据最近城市去重，地名没下好退回到达站数）/轨迹里程（滤跳点与>6h间隔）/点亮面积/照片数/打卡与到达站，canvas 1080x1440 分享图（封面照拼图），可保存 PNG/系统分享（网页版 navigator.share，不支持时先保存）
- 足迹海报：详情页生成 1080x1440（封面照+标题+时间+坐标+备注），保存/分享同上；安卓新增 AndroidFile.saveImage 走系统文件保存
- 轨迹导出 GPX/KML：打卡点 waypoint/Placemark + 轨迹线，安卓按扩展名给 MIME，网页版 Blob 下载
- 好友动态提醒：登录后每 5 分钟+回前台轮询好友 feed，seen 基线存 localStorage（首次只记基线不报旧打卡），新打卡安卓本地通知（AndroidNotify 桥，channel 好友动态，点开回 App；开关在列表页，开启时请求通知权限），网页版 toast+Notification（需授权）。限制：App 被杀/关掉时不轮询（无推送服务），打开后补报；好友申请不提醒
- 验证：内嵌 JS node --check；Node 抽函数实测 GPX/KML 生成+XML 解析、yearStats（里程滤跳点/城市去重/照片数）、IndexedDB 迁移/回读/打开失败回退/写入失败不切换（假 IDB）、好友提醒基线与不重复；apksigner v2/v3、aapt2 34/1.33；150KB 分片上传（中途 SSH 断连重试续传）服务器拼装 SHA256 与本地一致（60d6c3de…e332）后更新 version.json=34/1.33；网页版 build-web.sh 重建，仅 index.html+sw.js 分片上传哈希核对后替换 web/，ECS 本地 /web/ 等 200、两服务 active
- 未真机验证：IndexedDB 在用户 WebView 是否可用、报告/海报观感与保存、通知实际弹出需用户实测

</details>

<details>
<summary><b>v1.32 (versionCode 33)</b></summary>

- 地球足迹光点太亮修复（设计未动，只调辉光）：根因是记录发光底（opacity 0.8、半径 s*2.1）+到达光点（0.95）+轨迹光点（同区域多点）+定位蓝点四层 AdditiveBlending 加色叠加，区域级放大时叠成过曝白团盖图。辉光贴图核心收小（渐变 0.35→0.22）；记录辉光 opacity 0.8→0.42（高亮 1→0.75）、半径 s*2.1→s*1.55、内芯去纯白；到达光点 0.95→0.5、半径 s*0.55→s*0.42；轨迹光点 opacity 0.55、尺寸上限 0.032→0.02；定位蓝点 opacity 0.65、半径收小；弧线辉光/白芯略降。照片气泡标记、夜面灯光、昼夜效果未动
- 发布：150KB 分片逐片大小核对，服务器拼装 SHA256 与本地一致（d67f6217…9754）后更新 version.json=33/1.32，ECS 本地 curl 核对 APK 200 全量；网页版 build-web.sh 重建同步部署
- 未真机验证：光点亮度实际观感需用户更新后实测

</details>

<details>
<summary><b>v1.31 (versionCode 32) 优化版（设计未动）</b></summary>

- 同步可靠性/流量：api() 20 秒超时（弱网不再永久卡「同步中」）；合并结果与服务器一致时不全量推送（原每次同步都上传全部照片 base64）；轨迹点类变化最多 5 分钟同步一次攒批（记录变化仍 4 秒内）；失败退避重试 30s→60s→120s→300s；online 事件与回前台（久未同步）自动补同步
- 照片：createImageBitmap imageOrientation 修正 EXIF 方向（竖拍不躺倒）；体积自适应目标 dataURL ≤约300KB 逐级降质（正常照片仍 1200 长边 q0.8），省 localStorage 空间与同步流量；不支持时回退旧路径
- 启动：地球 three/earth-data/labels 三件套并行加载（原串行）；瓦片域名 preconnect/dns-prefetch
- 省电：页面隐藏停前台高精度 watchPosition（后台记录走原生服务不受影响）回前台恢复；原生轨迹 30s 合并后台不空转；TrackService 静止降频时 GPS 采样 60s→120s（网络 60s 兜底，移动即恢复）
- 列表/好友照片 loading=lazy+decoding=async；网页版 SW 缓存名带构建时间戳（发版即清旧缓存，刷新即新版）
- 发布：150KB 分片逐片大小核对（400KB 分片 SSH 断连弃用），服务器拼装 SHA256 与本地一致（APK c0197a67…a54a）后更新 version.json=32/1.31；网页版 tar 分片上传哈希核对后替换 web/，ECS 本地 /web/ 200、两服务 active
- 未真机验证：同步省流量/照片方向/省电实际效果需用户实测

</details>

<details>
<summary><b>v1.30 (versionCode 31)</b></summary>

- 街景地名补齐：新增面状地名（streets_polygons_labels，小区/学校）、公交站（public_transport）、楼名（addresses housename）标注层，POI 提前到 z14，添加顺序路名在下、地名/POI 在上碰撞优先，白字深描边；长帧降级不再关 POI 标注。实测 VersaTiles z14 瓦片 place_labels/pois 中文名数据充足，缺失是图层单薄+降级隐藏
- 建筑错位修复：主源换回与路名/地名同源的 VersaTiles/OSM 建筑（WGS-84 与卫星底图对齐），Overture 东亚建筑集降为备用（OSM 无建筑时才补）；默认高度 12~21 米；地形夸张 1.4→1.15 减小视觉错位
- 网页版共用 app/src/main/assets/index.html，已重跑 build-web.sh 并部署到 ECS ~/footprint-update/web/（分片上传哈希核对，ECS 本地 /web/ 200）
- 发布：400KB 分片上传，服务器拼装 SHA256 与本地一致（092ac1f1…ef4）后更新 version.json=31/1.30

</details>

<details>
<summary><b>网页版 PWA（2026-12-28）</b></summary>

- 构建：./build-web.sh 生成 web-dist/（复用 App Web 资源副本注入 manifest/SW/API 同源，不动安卓源码）
- 部署：web-dist 打包分片上传 ECS 解压到 ~/footprint-update/web/，由现有 footprint-update(18080) 托管，公网 https://miaomiao-ecs.tail28f3b2.ts.net/web/ ；API 同源 /api 仍走 footprint-account(18081)，账号/好友/同步与安卓互通
- 更新网页版：改 App 资源后重跑 build-web.sh 重新部署 web/ 即可（SW cache-first+后台更新，刷新一两次生效）
- 限制：网页版只在页面打开时记录轨迹（无后台记录）、定位/照片走浏览器权限、iOS 需 Safari 打开后分享→添加到主屏幕

</details>

<details>
<summary><b>v1.27 (versionCode 28)</b></summary>

- 卫星街景黑块根因：Overture 建筑绝大多数既无 height 也无 num_floors（实测 z14 瓦片 1929/2338、3471/3601），旧高度表达式 coalesce(height, 3*num_floors, 默认高) 对 null 做乘法求值报错，fill-extrusion-height/color 整条回退默认值（高度 0、纯黑），卫星图上散布贴地黑多边形。改 case 先判空再算：有 height 用 height，有 num_floors 用楼层*3，都没有走 9~18 米错落默认高；建筑恢复米白/暖棕立体挤出。设计/性能守则未动
- 未真机验证：黑块是否清零、建筑在地形上贴合需用户实测

</details>

<details>
<summary><b>v1.26 (versionCode 27)</b></summary>

- 地球灯光/清晰度：夜面灯火太假根因是近距离 5 点采样柔化把灯火糊成大块辉光+旧贴图蓝底漫射。改单点采样，夜面贴图从 8K 源重做 4096（去蓝底、伽马压漫射、高光软压缩、锐化灯芯，灯火细点状）；昼面贴图 4096→6144（8K 源降采样+锐化+微降饱和，区域级放大不糊，显存昼约100MB+夜约45MB 单上下文可承受）；晨昏辉光/极光收敛
- 建筑覆盖根因（实测）：OSM 中国小城镇建筑数据稀疏（同 z14 瓦片 VersaTiles 仅 36 栋，大城市 867~1458 栋），微软/Google 建筑集不覆盖中国。换 Overture Maps 建筑 PMTiles 主源（含东亚建筑数据集 CC-BY+OSM，同瓦片小城镇 2137 栋/大城市 2338 栋）；PMTiles 协议自实现（Range+目录解析+gzip，Node 实测读瓦片 192KB）；版号从 STAC 目录取最新缓存（旧版 60 天过期），失败自动回退 VersaTiles 建筑层
- 建筑近距离消失：图层 maxzoom 18→24、minzoom 13.5 提前出现，源 maxzoom14 过缩放复用，放大到顶建筑仍在
- 真实街景：底图改 Esri 卫星影像全缩放（水面/街道/山体真实影像），卡通 OSM 底图退为卫星源故障回退；道路/地名/POI/水面名改 VersaTiles 矢量标注层（白字深描边，卫星上可读，字体 OpenFreeMap glyphs 实测含中文范围）
- 3D 地形：AWS Terrain Tiles terrarium DEM（免费实测可达 z<=15）+ 山体阴影，夸张 1.4，山就是山不再是平面草地纹理
- 防卡死（硬要求）：错峰分批——卫星底图先出→建筑+0.5s→矢量标注+1.1s→地形+1.9s，用户摸屏全取消；长帧降级顺序①关地形/阴影②降像素比③关备用建筑/标注栅格/POI；单 WebGL 上下文、错峰倾斜等既有守则保留
- 未真机验证：卫星+地形+建筑同屏流畅度、Overture 瓦片国内速度、建筑在地形上贴合、地球新贴图观感

</details>

<details>
<summary><b>v1.25 (versionCode 26)</b></summary>

- 3D 建筑覆盖根因：旧主源 OpenFreeMap(OpenMapTiles) z14 瓦片只保留极少数建筑（实测同城市瓦片 61 栋），大片区域无楼。换 VersaTiles Shortbread 矢量瓦片主源（同瓦片实测 596 栋，height/min_height），OpenFreeMap 降备用源自动启用；新增建筑底面层、挤出提前到 z14、无高度建筑按 id 哈希 9~18 米错落默认高、高度渐变配色+垂直渐变侧面阴影+光照方向，高度封顶 200。错峰加载/不透明通道/过缩放复用等防卡守则保留，降级时连底面层一起关
- 地球恢复高清：像素比 1.5→min(dpr,2.25)、MSAA 开回、球面分段 64x48→96x72（云层/大气同步）、各向异性上限 8→16、近距离贴图柔化减弱（夜面灯光更细腻）；自适应兜底：持续长帧才逐级降像素比（最低 1.5，本会话记住），默认不低画质
- 发布：150KB 分片上传，服务器拼装 SHA256 与本地一致（bff364cb…7514）后更新 version.json=26/1.25
- 未真机验证：VersaTiles 瓦片在用户网络可达性/速度（连不上会自动切 OpenFreeMap 备用源）、建筑密度下街道流畅度、地球高清观感

</details>

<details>
<summary><b>v1.24 (versionCode 25)</b></summary>

- 铁律不变：已定设计不改，地球不动，只修街景松手卡死。用户反馈 1.23 后地球不卡，街景放大到街道级松手、自动变正对视角后卡住
- 根因：捏合松手时 zoomend+moveend 双触发，自动倾斜动画（pitch55）、建筑矢量源加载+挤出几何生成、标题反查同一瞬间全压上；倾斜后可见范围暴涨瓦片成倍，主线程/GPU 峰值卡死，画面停在倾斜前正对视角（截图无建筑挤出正是卡在加载/倾斜起点）
- 错峰：手势结束统一入口 s3GestureEnd 合并双触发，松手只更新标题；建筑延后 0.5 秒加载；自动倾斜延后 0.9 秒且等建筑源就绪（最多再等约 2.4 秒）才 0.9 秒缓倾斜到 55°（最终设计不变）；用户再摸屏幕（touchstart/mousedown/wheel）取消待执行自动动作；styledata 补建筑也走错峰流水线；destroyStreetMap 清理新增定时器
- 建筑挤出降载：源 maxzoom14 过缩放复用、过滤 5 米以下小建筑、高度封顶 120→80（备用源原无封顶一并封）、不透明度改 1 走不透明通道（半透明挤出排序混合是 GPU 峰值大头），视觉几乎不变
- 发布：150KB 分片逐片传+大小核对，服务器拼装 SHA256 与本地一致（652a03c6…be71d）后更新 version.json=25/1.24，ECS 本地 curl 核对无误
- 未真机验证：街道级松手是否还卡、倾斜时机手感需用户实测

</details>

<details>
<summary><b>v1.23 (versionCode 24)</b></summary>

- 铁律不变：已定设计不改，只修资源累积泄漏。用户反馈 1.22 后进街景卡、第一次回地球没卡、第二次回地球卡
- 累积泄漏清单：①地球昼/夜/云贴图每次重建都重新解码 4096 JPEG（TextureLoader+data URL），回地球主线程/GPU 上传反复堵；②freeGlobeGPU 只 renderer.dispose+forceContextLoss，不 traverse dispose 场景几何/材质/纹理，texCache 直接丢弃不 dispose；③destroyStreetMap 未清 _styleTimer/地名反查 s3PlaceTimer/建筑徽章重试定时器，销毁后仍触发；④性能监测 rAF 循环关开快速切换可能叠加；⑤地球近处预取瓦片每 2.5 秒 18 张洪泛抢主线程；⑥街景首帧四层栅格（卫星/底图/标注/交通）同时抢带宽
- 修复：解码后贴图 Image 全局缓存（重建只新建 GPU 纹理，旧异步回调不写死对象）；freeGlobeGPU 遍历场景逐个 dispose 几何/材质/纹理+texCache 逐个 dispose+隐藏标注 DOM+清 pointers；街景全部定时器成对清理+纸飞机标记移除+性能监测代次作废防 rAF 叠加；预取改 z11 九张+8 秒节流；标注/交通栅格层揭开 1.2 秒后才加（首帧只下卫星+底图，视觉最终一致，setStyle 后 styledata 补加）；地球关 MSAA、像素比 1.75→1.5、球面分段降低；地名标注约 10fps 且过渡期不算；照片气泡纹理缓存上限 40
- 发布：150KB 分片逐片传+大小核对，服务器拼装 SHA256 与本地一致（fc50610e…18b8a）后更新 version.json=24/1.23，ECS 本地 curl 核对无误
- 未真机验证：进出街景多次是否仍卡需用户实测

</details>

<details>
<summary><b>v1.22 (versionCode 23)</b></summary>

- 铁律不变：已定设计不改，只深挖主线程卡死。用户反馈 1.21 后进街景仍卡、回地球也卡
- 热点审计证据：①地名标注 updateGlobeLabels 隔帧全量跑 2618 条（逐条三角函数+Vector3 分配+clone 投影+排序+90 个 DOM innerHTML/style 写）约30fps，是地球主线程卡顿/GC 主因；②refreshGlobePoints 每次回地球/定位重建全部几何+canvas 发光贴图且旧几何/材质/贴图不 dispose，GPU 与内存双漏，越进出越卡；③computeArrivals 每次回地球/进街景全量重算聚类，arrivalName/s3LocalPlace 反复全量扫描 2618 条地名；④initGlobe 每次重建都新增 window resize 监听累积；⑤styledata 加载期连发反复建图层/刷标记；⑥地球背后 Leaflet setView 预加载瓦片洪泛+迷雾重绘与街景抢主线程；⑦回地球同步做销毁+重建+到达计算+光点重建堵死首帧
- 优化：标注单位向量预计算缓存、零分配投影、节流约15fps、DOM 内容不变不写、只隐藏上次显示数；光点层签名守卫+dispose+发光贴图缓存；到达聚类/地名反查/标题地名全部签名或坐标缓存；resize 监听只绑一次；styledata 防抖250ms；取消 Leaflet 后台预加载；回地球重活分帧（首帧先出）；动画循环代次单例防 rAF 叠加；太阳方向1秒更新；建筑源 z>=15 才加载、瓦片缓存层级3；长帧自恢复降级再降像素比1.25
- 未真机验证：进出街景/回地球流畅度需用户实测

</details>

<details>
<summary><b>v1.21 (versionCode 22)</b></summary>

- 铁律不变：已定设计不改，只修街景卡死。用户反馈：第一次进街景没渲染完卡住，第二次进整屏深蓝黑屏（只有 DOM 标记气泡）
- 根因判断（不是单纯手机带不动，是资源管理问题）：Three 地球（4096 昼+夜双贴图各约45MB显存含mipmap、云层、DPR2.5+MSAA帧缓冲）与 MapLibre 街景两个 WebGL 上下文长期同时存活，预热期还同时渲染，显存压力触发系统回收街景上下文（webglcontextlost）；旧代码上下文丢失后只回地球、不销毁 map 对象，第二次进复用已死的 map，canvas 永不恢复=整屏黑屏只剩 DOM 标记。证据：截图标记/气泡（DOM）正常而 canvas 全黑、第一次渲染中途卡（上下文中途被回收）、地球单独用一直正常
- 修复：同一时刻只保留一个 WebGL 上下文——进街景揭开后 freeGlobeGPU（dispose+forceContextLoss+移除canvas，回地球自动重建，贴图 base64 还在）；回地球前 destroyStreetMap（map.remove 释放 worker/GPU，下次进街景全新创建，瓦片走 HTTP 缓存）；s3Fallback 同样销毁失败 map 不复用；地球 canvas 上下文丢失自动重建；预热过渡期地球降到约20fps让 GPU 给街景首帧
- 降载：地球 pixelRatio 2.5→1.75、街景 pixelRatio 1.75→1.5、瓦片缓存 140→80、Manifest largeHeap=true
- 发布：150KB 分片逐片传+大小核对，服务器拼装 SHA256 与本地一致（1b4e79fa…a41）后更新 version.json=22/1.21，ECS 本地 curl 核对无误
- 未真机验证：反复进出街景是否还卡/黑、回地球重建速度需用户实测

</details>

<details>
<summary><b>v1.20 (versionCode 21)</b></summary>

- 铁律不变：已定设计不改，只优化街景渲染速度与缩小回地球
- 街景渲染慢根因：进街景时 sat/base/labels/roads 四层栅格 + buildings/buildings2 两层矢量同时抢下载，首帧等全部瓦片下完才揭开。优化：建筑矢量源按需加载（z>=14 才 addSource/addLayer，备用源需要时才加）；sat 层 maxzoom 11 且 z10.5 前淡出完、labels maxzoom13/roads maxzoom12（街道级底图自带标注，不重复下）；地球放大到 z<1.9 就提前预热并预取 z10/z11 底图瓦片进 HTTP 缓存；首批瓦片到就揭开（不等全部），等待期间保留地球画面+加载提示最迟 5 秒揭开，不黑屏；瓦片缓存 90→140 减少来回缩放重下
- 缩小回地球根因：旧阈值 zoom<=2.2，要从街道一路捏小十几级每级等瓦片，实际捏不到。改与放大进街道对称：街景 minZoom 8.5，捏合缩小到 z<=8.6 自动连贯回设计地球（播放/面板打开时不触发）
- 未真机验证：首帧速度、缩小回地球手感需用户实测

</details>

<details>
<summary><b>v1.19 (versionCode 20)</b></summary>

- 铁律：已定设计（日夜灯光 3D 地球主界面、连贯放大进街道、标题栏、按钮布局）不改，只优化过渡与性能
- 放大黑屏根因：地球先淡出隐藏、街道地图首帧/瓦片未就绪就接管，中间整屏深蓝黑屏；且自动 1.5 秒飞到 zoom16 像模式切换。修复：街道在设计地球背后预热渲染（prewarm 透明层），首帧/瓦片就绪才与地球交叉淡入（同中心同朝向，最迟 2.8 秒揭开+加载提示），全程有画面
- 连贯放大：捏合/双击/滚轮进入街道后不自动飞，用户继续捏合一路放大（起始 zoom10.5 与地球贴近视角衔接）；点「放大到 3D 街道」按钮才 2.8 秒缓慢连续飞到 15.5
- 预热：地球放大到 z<1.22 时提前加载 MapLibre 脚本+预取瓦片；修 loadMapLibre 回调队列只触发第一个的 bug
- 黑屏看门狗：揭开后 3.5 秒无渲染自动 resize 重绘，再 3 秒仍无回设计地球并提示；WebGL context lost 同样回地球恢复；街道加载失败不再回退平面图/黑屏，统一回设计地球
- 未真机验证：交叉淡入观感、继续捏合连贯性需用户实测

</details>

<details>
<summary><b>v1.18 (versionCode 19)</b></summary>

- 恢复设计好的 Three 日夜灯光地球为主界面（用户不接受球面卫星图）：默认打开/回地球都是真实贴图+晨昏线+夜面灯火+云层+大气+极光+月亮+地名标注+照片气泡针；修 loadThree 回调 bug（done 未定义）与回调队列
- 到达标注上设计地球：发光圆点+站间发光弧线+地名小字+最近到达气泡（可关）；纸飞机播放改在设计地球上（地球跟随转动、弧线在球面、站序/大字地名/暂停退出）；标题栏按地球中心显示地名
- 过渡：地球放大到底淡出、球面街道同中心区域级连续飞到街道级倾斜（3D 建筑/路名）；街道缩小到 zoom<=2.2 或点🌍/返回键回设计地球；回地球入口常驻
- 街道卡死优化：antialias 关、pixelRatio 上限 1.75、瓦片缓存 90、建筑层 minzoom15+关垂直渐变+高度封顶、建筑查询节流 4 秒小范围（源已加载不误报徽章、徽章超时自动消失）、到达标签 DOM 上限 14、标记/弧线数据签名防重复刷新、加载层不挡触摸、长帧自动降级（关备用建筑/标注/交通层）
- 发布：150KB 分片上传服务器拼装 SHA256 与本地一致（c66b0482…a796）后更新 version.json=19/1.18
- 未真机验证：设计地球恢复观感、过渡手感、街道拖动流畅度需用户实测

</details>

<details>
<summary><b>v1.17 (versionCode 18)</b></summary>

- 统一地球远景缩放按屏宽算完整球体（globeZoom），minZoom 0，星空背景层

</details>

<details>
<summary><b>v1.16 (versionCode 17)</b></summary>

- 默认打开就是统一地球：street3dView 在 HTML 里默认 open+loading，避免先闪平面图；首次定位后远景地球自动转到当前位置（不再把平面图 flyTo 街道级抢视图）。底部操作栏新增「🌍 地球」按钮（打卡/定位/倾斜/足迹/地球），任何缩放点它飞回地球远景（zoom2.6、北朝上）；返回键 zoom>3.2 先回地球、远景才退出；closeStreet3d(true) 回地球时居中当前位置并重置 bearing（截图地图倒置是双指旋转 bearing 未复位）
- 放大卡死根因：maxZoom19 + 5 个栅格源（底图/卫星/标注/交通）高 zoom 瓦片风暴 + 两个矢量建筑层同时拉伸渲染（双份瓦片+双层 extrusion）+ s3CheckBuildings 在 moveend/zoomend/idle 全屏 queryRenderedFeatures。修复：maxZoom 封顶 18（街道级足够，平面图同步封顶）、标注/交通层 maxzoom15（近景 OSM 底图自带标注）、建筑备用层默认隐藏仅主源无图时启用、建筑查询节流 2.5s 且只查屏幕中心区域、raster-fade-duration 0、maxTileCacheSize 180
- 照片气泡针不见：标记只在 load 时刷、styledata 不补刷，且到达气泡盖住同位置照片针。修复：styledata 时标记数与记录数不一致自动补刷、照片针 z-index 高于到达标签、到达气泡上移避开照片针
- 到达气泡过大：width:max-content+max-width72vw 缩小，新增 ✕ 关闭（关闭后同一站不再自动弹，播放时仍弹）
- 标题栏地名不一致：s3LocalPlace 原按经纬度欧氏距离最近邻且层级混选，中心在中国也可能选到邻国标签点。改按缩放只取对应层级（远景国家/中景省/近景市）、经度差乘 cos(纬度) 修正、距离上限外不硬凑
- 发布：150KB 分片上传，服务器拼装 SHA256 与本地一致（a1a7adbd…2ac）后更新 version.json=17/1.16，ECS 本地 curl 核对无误
- 未真机验证：放大到 18 的流畅度、照片针远近景显示、回地球手感

</details>

<details>
<summary><b>v1.15 (versionCode 16)</b></summary>

- 修复整屏灰色「API KEY REQUIRED」瓦片：CartoDB basemaps 已改需 API key 且返回 HTTP 200 灰色报错图（不触发 tileerror）。全线弃用 Carto：平面图卫星标注换 Esri Reference World_Boundaries_and_Places + World_Transportation（免费无 key、透明 PNG，本机实测 200）；MapLibre 地球 labels/roads 同换 Esri Reference，备用底图源 Carto light_all 换 Esri World_Street_Map。瓦片容错：标注层 tileerror 摘层不盖图、街道层失败切 Esri 备用源、卫星层失败自动切回街道图，均 toast 提示
- 修复「3D 地球打不开」根因：openStreet3d 回调里误调 closeGlobe()，而 closeGlobe 会把刚打开的 street3d 一并关掉（open=false+移除 open 类），点🌍立刻被关回平面图；改为只收起旧 Three 地球并重申 street3d 打开状态。另修 loadMapLibre 加载中回调被丢弃（改回调队列）、重开地球 tilesOk 被清零后 data 事件不再触发导致误切备用源/回退平面图（改查 isSourceLoaded，s3WatchTiles 超时前也复查）；openGlobe 自愈（open 标记与视图类不一致时重新显示+resize）
- 外部源逐一实测（本机 curl）：OSM 瓦片 200、Esri Imagery/Street/Reference 标注与交通 200、OpenFreeMap planet TileJSON 200、Shortbread mvt 200、Nominatim reverse 200、中文维基 summary 200；容错：建筑双源互备+徽章重试、反查/维基失败只保留本地地名/名称坐标不编造、更新源多 URL 容错（既有）
- 未真机验证：Esri 标注在用户网络速度、地球重开手感

</details>

<details>
<summary><b>v1.14 (versionCode 15)</b></summary>

- 到达新地方自动标注：轨迹停留聚类（2km 半径内停留≥8分钟，或≥8点且≥3分钟）+ 打卡记录，4km 内合并同一站按首次到达排序；无停留数据时轨迹每≥10km 取一到达点兜底。地名=记录标题>反查缓存（Nominatim 节流1.3s、最多20站/轮、localStorage 缓存）>本地地名数据最近城市
- 地图标注（统一地球 MapLibre 图层）：到达地发光圆点+地名小字（HTML 标记，最多40个标签）+ 到达地周边粉色高亮圈（去过区域染色简单版）+ 站间发光弧线（贝塞尔弓形，辉光层+白芯层）；最近到达地白色胶囊气泡（✓+地名+到达时间）
- 列表页「到达记录」：站序/地名/到达时间/停留时长/来过次数，点按飞到该站
- 播放足迹（地球底部「▶ 足迹」或列表按钮）：白色纸飞机小箭头（粉红折面 SVG）沿弧线逐站飞行并指向行进方向（屏幕投影算角度），路线随箭头生长（部分弧线实时更新），到达弹气泡+左下大字地名/时间+右上站序 n/总站，镜头跟随（缩放按站距），可暂停/继续/再播/退出，播放中锁定地图手势，返回键先退出播放
- 逻辑自测：Node 抽取判定/弧线函数用模拟轨迹验证（两停留地+一打卡=3站、停留时长、兜底采样）
- 未真机验证：弧线/气泡/纸飞机在 globe 投影下实际观感、镜头跟随流畅度、反查地名可达性

</details>

<details>
<summary><b>v1.13 (versionCode 14)</b></summary>

- 统一地球主视图（用户三度强调不要模式切换）：打开就是 MapLibre globe 球面地图（卫星影像贴球面+大气 sky+地名标注层），双指一路放大街道/建筑直接在球面长出来，缩小回太空，全程同一地图实例、无「3D 街道」模式标题栏、无 Three 地球切换跳变。Three 日夜灯光地球代码保留但不再作主视图（取舍：统一地球优先，日夜 shader 暂退场）
- 标题栏实时地名：顶部显示当前中心地方/城市（远景本地地名数据大洲/国家/省，近景 Nominatim 反查节流1.2s+缓存+停稳才请求，显示城市·区+路名）
- 街道标注：Carto light_only_labels 标注层全缩放叠加在建筑层之上（路名/地名/POI），卫星底图上也显示；OSM 街道底图本身带标注
- 建筑立体：双矢量源容错（OpenFreeMap building render_height + OSM Shortbread buildings 备用层），颜色按高度渐变+垂直渐变阴影、最低高度9m；进街道 z>=15 自动倾斜55°（手动压平后不强拉）；建筑没加载出来显示状态徽章可点重试换源，不再悄悄变平面
- 删/增/改标记同步：renderMarkers 同步刷新平面图+球面地图+地球气泡针，删除后立即消失不需刷新
- 返回键：街道近景返回先缩回太空，地球远景返回退出；选位置/列表/搜索入口在地球顶部，保存后回地球

</details>

<details>
<summary><b>v1.11/v1.12 (versionCode 12/13)</b></summary>

- 3D 街道白屏根因：远程 OpenFreeMap Liberty 样式背景已加载（米白 #f8f4f0）但矢量瓦片未出，疑 file:// 下 new Worker(文件) 被 WebView 拦截和/或 tiles.openfreemap.org 国内不可达。修复：样式 JSON 内联（栅格底图 OSM 与平面图同源真机已验证 + Esri 卫星层按缩放淡出 + OpenFreeMap 矢量仅做建筑拉伸，挂了不白屏）、worker 代码 base64 内嵌转 Blob URL 启动、加载中提示、8 秒无瓦片切 Carto 备用源、再 8 秒明确提示回退平面街道图
- 统一地球（用户澄清不要模式切换）：升级 MapLibre GL 5.24.2 globe 投影+sky 大气，地球放大到底无缝进入球面地图（卫星→街道按缩放淡变，z8.5 接上继续捏合，z15+ 自动倾斜看 3D 建筑，缩到 z<=5.5 回太空地球），去掉「3D 街道」模式标题栏；远景保留 Three 日夜灯光地球，近景球面街道，感知为同一个地球一路放大
- 权限审计：删 ACCESS_NETWORK_STATE（未用）、REQUEST_IGNORE_BATTERY_OPTIMIZATIONS（改跳系统电池优化设置列表，无需权限）；allowBackup=false、usesCleartextTraffic=false。保留：INTERNET（瓦片/搜索/更新）、精确定位+粗略定位（蓝点/打卡/点亮）、后台定位+前台服务+定位前台服务类型（用户主动开启后台记录才用）、通知（后台记录常驻提示）、开机自启（后台记录重启恢复）、安装更新（应用内更新）。列表页新增「隐私与权限」说明页
- 开发者未验证警告：自用 debug 签名未上架，消除需用户本人到手机厂商应用商店开发者平台实名备案/签名校验，Muse 不能代办身份证；换正式签名会断覆盖安装丢本地数据，故暂不换
- 发布：200KB 分片上传服务器拼装 SHA256 与本地一致（36125ca0…e613）后更新 version.json=13/1.12；APK 3.1M
- 未真机验证：MapLibre 5 globe 投影/Blob worker 在用户 WebView 实际表现、Esri 卫星与 OpenFreeMap 建筑瓦片国内速度

</details>

<details>
<summary><b>v1.10 (versionCode 11)</b></summary>

- 地名修正：删除 Natural Earth 国家层「中华民国」条目（台湾已有省级标注「台湾」）；斯威士兰→埃斯瓦蒂尼、北塞浦路斯土耳其共和国→北塞浦路斯、福克兰群岛→马尔维纳斯群岛；台湾城市拼音配中文（新北/台中/高雄/台南/中坜/彰化/新竹/桃园/基隆/嘉义/屏东/花莲）、南浦/大阪/横滨/仙台/大邱/仁川
- 放大进街道根因：overZoom 阈值 0.55 需在放到底后再张开 73% 手指距离，捏不到；降至 0.12（约再张开 13%），接近底（z<1.08）即开始累积，缩小才清零抬手重捏不清零；「放大到 3D 街道」按钮提前到 z<1.65 显示
- 3D 街道（用户澄清不要 2D）：MapLibre GL JS 4.7.1 CSP 构建打包 assets/maplibre/（js+css+csp-worker 同目录，setWorkerUrl 相对路径，MainActivity 开 AllowFileAccessFromFileURLs/UniversalAccess），OpenFreeMap Liberty 矢量样式含 building-3d fill-extrusion，pitch 55° 倾斜、双指倾斜旋转、maxPitch 70；地球放大到底继续捏合/双击/按钮进入，zoom16 接上，缩到 z<=10 回地球；照片气泡标记/定位蓝点/打卡/定位/倾斜开关在 3D 街道保留，返回键先回地球；样式 12 秒加载不上回退 Leaflet 平面街道图
- 夜面柔化：shader 加 uCamZ，近距离（z<1.45）昼/夜贴图 5 点采样混合，减轻像素块
- 发布：150KB 分片顺序上传（并行更易断），服务器拼装 SHA256 与本地一致后更新 version.json=11/1.10；APK 2.5M→2.8M
- 未真机验证：MapLibre worker 在 file:// WebView 实际加载、3D 建筑观感、OpenFreeMap 瓦片国内速度（本机无头 Chrome 被 WebGL 策略拦截无法渲染）

</details>

<details>
<summary><b>v1.9 (versionCode 10)</b></summary>

- 日夜灯光地球：自定义 shader 按太阳方向混合昼面贴图与夜面城市灯光贴图（Solar System Scope 8K Earth Nightmap，基于 NASA Black Marble，CC BY 4.0，降采样 4096x2048 并增强金黄灯火，base64 内嵌 earth-data.js 的 EARTH_NIGHT_DATA）；晨昏线平滑过渡+暖色辉光带；极区夜面淡淡极光带（shader 内流动）；云层保留；远景月亮精灵按真实月相画阴影
- 时间控制：地球 ⚙️ 面板内时间滑杆（±12 小时偏移）+ 播放日夜（约48秒/天）+ 回到实时，默认真实 UTC 太阳直射点
- 标注开关：⚙️ 面板开关地名/经纬线（30°网格）/赤道（橙红）/回归线+极圈（黄/青），默认只开地名
- 卫星图图层：平面图 🛰️ 按钮切换 Esri World Imagery 卫星瓦片 + CartoDB light_only_labels 地名标注（均 WGS-84 免费公开瓦片，国内可达性取决于网络，连不上切回街道图），偏好持久化；迷雾/标记/中心针在卫星图照常
- 地点信息卡：搜地名先弹卡（名称/坐标/中文维基百科摘要+缩略图，查不到只显示名称坐标不编造），卡里「在这里打卡」进中心针微调
- APK 1.6M→2.5M（夜面贴图 base64）；发布分片上传哈希核对后更新 version.json=10/1.9
- 未真机验证：shader 实际观感（昼夜过渡/灯火亮度/极光）、卫星瓦片国内加载速度、维基摘要接口可达性

</details>

<details>
<summary><b>v1.8 (versionCode 9)</b></summary>

- 地球放大到街道（方案B无缝衔接）：评估过 MapLibre globe 投影+OSM 栅格（方案A），但会丢掉现有真实地球观感（昼夜/云层/大气），且 file:// WebView 内 worker/WebGL 本机无法验证（无头 Chrome 被 WebGL 策略拦截），风险大；选 B 复用已验证 Leaflet 街道图
- 地球捏合放大到底（z=1.03）继续捏合累积 overZoom>0.55（或双击到底/滚轮继续/点「放大到街道」按钮）自动进街道：z<1.22 时先在地球背后预加载 z15 街道瓦片，过渡时地球 scale 放大淡出、平面图 z16 接上，可继续放大到 z19 看具体街道地名路名；照片气泡针/迷雾/定位蓝点在街道图照常
- 街道探索模式（streetExplore）下平面图缩到 z<=5 自动回地球并转到当前中心；选点模式/面板打开时不自动回，避免打断流程
- 瓦片需联网（OSM，与平面图同源 WGS-84 无偏移）；未真机验证过渡手感

</details>

<details>
<summary><b>v1.7 (versionCode 8)</b></summary>

- 地球地名标注：assets/labels-data.js（约96KB，2619条）= Natural Earth 国家 NAME_ZH（177，public domain）+ 全球城市（1845，pop≥25万或首都，常见城市中文名对照）+ Wikidata 中国省份34/地级市291中文名（CC0）+ 中国小地名265（拼音，放大才显示）+ 大洲7
- 标注渲染：HTML 覆盖层逐帧投影（隔帧更新、DOM 池90复用），按相机距离分级（洲5.4/大国4.3/国家3.4~2.2/省份2.5/大城市2.6~2.1/地级市1.65/小地名1.35~1.22），背面隐藏+边缘淡出，优先级贪心碰撞抽稀（网格占位），躲开顶栏/底部按钮
- 放大到 z<1.32 出现「切平面图看街道」按钮；平面图按钮/该按钮都切到地球当前中心经纬度（逆四元变换，Node+three 数值验证往返一致），平面缩放按地球距离映射 14/12/9/6/4
- 平面缩放流畅度：迷雾动画中冻结（zoomstart 淡出、movestart 冻结、zoomend/moveend 重绘恢复，不再逐帧全屏挖洞）；迷雾 canvas 放大留 40% 边距拖动不露边、dpr 上限 2→1.5、视口外经纬度粗筛；瓦片 keepBuffer:3 预加载 + updateWhenZooming:false/updateWhenIdle（缩放中先缩放已有瓦片、停稳加载，detectRetina 高清保留清晰度不降）；地图 zoomAnimationThreshold/wheelPxPerZoomLevel
- 发布：SSH 多次断连，60KB 分片逐片传+大小核对、服务器拼装 SHA256 与本地一致后才更新 version.json=8/1.7

</details>

<details>
<summary><b>v1.6 (versionCode 7)</b></summary>

- 真实感：贴图换 Solar System Scope 8K Earth Daymap（基于 NASA 数据，CC BY 4.0）降采样 4096x2048 JPEG q88 略降饱和 + 2048 云层 alphaMap 缓慢自转；昼夜光照（按 UTC 估算太阳直射点，环境光降、自发光 0.16），大气辉光收细减弱，ACES 色调映射
- 朝向核对：lat/lng 公式与 Three SphereGeometry UV 一致（u=(lng+180)/360），贴图采样点（撒哈拉/太平洋/格陵兰）正确无镜像偏移；截图发假主因是 orientGlobeTo 任意滚转，已改北极朝上定向（数值验证目标点正对相机、东在右北在上）
- 画质：devicePixelRatio 上限 2.5、抗锯齿、各向异性过滤上限 8；8192 贴图显存约 180MB 太重未用，4096 约 45MB 平衡流畅；APK 610K→1.6M
- 平面图：Leaflet detectRetina 高清瓦片，仍 OSM WGS-84 与定位/记录坐标一致，无 GCJ-02 偏移
- 发布注意：APK 变大后 publish-update.sh 的 base64-over-SSH 易断，需分片上传（每片独立文件覆盖写、服务器拼装、哈希核对）后再更新 version.json

</details>

<details>
<summary><b>v1.5 (versionCode 6)</b></summary>

- 地球缩放放宽：相机 z 1.03（贴近地表看城市/区域）~5.4（全景），双击放大/回全景；放大时拖动变慢、自动旋转停、大气辉光淡出防糊屏
- 记录标记改封面照片气泡针+发光底，大小随缩放自适应；保存打卡后回地球自动转到新标记、放大并高亮闪烁+弹卡片；轨迹光点大小随缩放自适应

</details>

<details>
<summary><b>v1.4 (versionCode 5)</b></summary>

- 地球常驻主界面：打开默认 3D 地球（globeView 默认 open 防闪屏），底部入口 📸打卡/📍选位置/🗂️列表/◎定位/🔍搜地名；选位置/搜地名切平面图，保存/取消后回地球（returnGlobeAfterFlow 标记，保存后地球转到新记录处 globeFocus）；打卡有定位时面板直接盖在地球上
- 修复黑球：根因 TextureLoader 相对路径 earth.jpg 在 file:// 下被 WebView 跨源拦截；贴图改 base64 内嵌 assets/earth-data.js（源图 earth-source.jpg 在工程根目录），data URL 加载 + emissiveMap 自发光 0.58 + 环境光 1.0，加载失败 toast 兜底
- 修复返回退出：MainActivity.onBackPressed 经 evaluateJavascript 问 window.__footprintBack（大图→搜索结果→面板→选点→地球卡片→地球退出/平面图回地球）；Manifest enableOnBackInvokedCallback=false 保侧边手势走 onBackPressed
- 修复蓝色迷雾遮挡：drawFog 在选点或任一面板打开时不绘制，关面板恢复
- 面板点空白关闭：#scrim 遮罩（z1250，面板 z1300 盖在地球上），点遮罩=dismissSheets（与取消一致）
- 已发布 ECS 更新源 version.json=5/1.4，服务器 APK 哈希与本地一致（首次发布 SSH 断连截断，重发成功）

</details>

<details>
<summary><b>v1.3 (versionCode 4)</b></summary>

- 3D 地球视图：🌍 按钮切换（与 2D 地图并存，打卡/选点仍在 2D）；Three.js r128 打包进 assets/three/（点开才懒加载），地球贴图 assets/earth.jpg（NASA Blue Marble 4096x2048 原图缩至 2048x1024，约300K，源自 three-globe 示例图）
- 星空+大气辉光；记录点橙粉发光（点按出封面卡片进详情，背面点不响应），轨迹青绿光点（抽稀≤3000），当前位置蓝点呼吸；初始转到当前位置/最近记录，闲置3秒自动缓转可关；拖动旋转/双指缩放/滚轮缩放
- WebGL 不可用时提示并留在 2D；未真机验证 WebGL 表现
- 已发布 ECS 更新源 version.json=4/1.3（发布脚本内 ECS 本地 curl 核对；公网 Funnel 此前已由主会话浏览器核实可达）
- 更新源容错：MainActivity UPDATE_URLS 数组依次尝试（主=ECS+Funnel，备用1/2 预留空位）；version.json 可带 apkUrls 数组下载容错；全部失败只提示不影响使用。ECS 2027-03-20 到期后：把新托管（如 GitHub Releases/对象存储）的 version.json 地址填入备用位发一版；若到期前没发带备用地址的版本，旧版将查不到更新（软件本身和本地记录不受影响，可手动装新版恢复）
- 后台记录：TrackService 前台服务（location 类型，通知常驻可暂停）+ BootReceiver 开机自启（已开启时）；LocationManager GPS+网络，20s/25m 采样，静止降频 60s/50m，精度>100m/跳点丢弃；原生点存 filesDir/track_native.txt，WebView 经 AndroidTrack.drainPoints() 合并去重进 localStorage（打开时+每30s+回前台）；开关在记录列表页，首次打开弹窗引导；权限：ACCESS_BACKGROUND_LOCATION 需设置选始终允许（App 内分步引导跳设置）、POST_NOTIFICATIONS、电池白名单引导

</details>

<details>
<summary><b>v1.2 (versionCode 3)</b></summary>

- 走过自动点亮（迷雾）：Leaflet fogPane(450) canvas 铺半透明暗色，destination-out 径向渐变精灵在轨迹点（半径110m）/照片记录点（260m）挖洞；move/zoom 重绘，rAF 节流+屏幕网格抽稀；选点模式自动让开
- 轨迹记录：打开 App 期间 watchPosition，移动≥25m 记一点（精度>100m 与疑似跳点丢弃），localStorage footprint_track_v1，上限20000点超限抽稀旧点；后台记录未做（需前台服务+后台定位权限）
- 迷雾开关 🌫️ 按钮/统计条点按，偏好持久化；统计条显示已探索面积（约100m网格粗估）+轨迹点数
- 已发布到 ECS 更新源（version.json=3/1.2）；Funnel 仍待用户启用，公网暂不可达

</details>

<details>
<summary><b>v1.1 (versionCode 2)</b></summary>

- 选位置改中心针：针固定屏幕中心，拖地图选点（选位置添加/编辑选点/改位置统一），停下显示坐标+附近地名（Nominatim 反查）
- 多图：一个记录多张照片，多选/连续拍照添加，删单张、点设封面，详情横滑+点开大图；旧单图记录自动迁移
- 应用内更新：启动自动检查 + 列表页「检查更新」；更新源 ECS ~/footprint-update（python http.server 127.0.0.1:18080，systemd 服务 footprint-update），经 Tailscale Funnel 暴露 https://miaomiao-ecs.tail28f3b2.ts.net/version.json
  - 发布新版：先 build.sh（改版本号）再 ./publish-update.sh <versionCode> <versionName> <说明>
  - 前提：tailnet 需启用 Funnel 并在 ECS 执行 sudo tailscale funnel --bg 18080

</details>
