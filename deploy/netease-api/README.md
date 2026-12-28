# 网易云音乐授权服务与联调工具

**安装 Halo 插件请先读[完整部署教程](../../docs/deployment.md)。** 正式绑定使用 `netease-bridge`，它通过社区项目 [NeteaseCloudMusicApi 4.34.1](https://www.npmjs.com/package/NeteaseCloudMusicApi/v/4.34.1) 访问上游。这个第三方服务与网易云官方开放平台无关。

| 需求 | 正确入口 |
| --- | --- |
| 在已有 Halo 上快速安装 | [从 GitHub 在线运行或手动上传安装文件](../../docs/deployment.md#快速安装) |
| 已有 1Panel 或 Compose 站点，想自行管理部署 | [手动接入原站](../../docs/deployment.md#已有站点)，只新增授权服务 |
| 从零试用 Halo 和插件 | [本地试用](../../docs/deployment.md#本地试用)，同时启动 `halo228` 与 `netease-bridge` |
| 只想确认之前部署的授权服务还在不在 | [检查现有服务](../../docs/deployment.md#先查现状)，先保留现有密钥和绑定 |
| 开发时单独联调社区接口 | 本目录的 `compose.yaml` 默认只启动匿名查询服务，`account` 仅供一次性诊断。这两项都不能完成 Halo 后台绑定 |

## Halo 账号绑定

大多数站长可直接按[部署教程](../../docs/deployment.md)操作。以下保留同一 Compose 项目合并配置的用法。已经单独部署授权服务的站点无需再做一次。

正式绑定使用 `bridge` 镜像阶段。Halo 和授权服务通过同一台主机的专用 Compose 网络连接，固定目标为 `https://netease-bridge:13002`。授权服务不向宿主机发布端口。插件只信任部署时挂载的服务证书，并为每次请求附加服务令牌。只有健康检查可匿名访问。不要将授权服务暴露在公网或接入额外的共享网络。

以下 PowerShell 示例仅适用于原 `compose.yaml`、`deploy/` 和 `.netease-secrets/` 同属一个项目根目录，且原 Halo 服务名为 `halo228`、使用默认网络的情况。请沿用原项目名和环境配置，保留原数据卷和网络。其他站点需要适配 [halo.compose.yaml](./halo.compose.yaml) 的服务名、挂载和构建路径。多文件合并时请注意 [Compose 的路径解析规则](https://docs.docker.com/compose/how-tos/multiple-compose-files/merge/)。仅首次安装时初始化密钥，先检查服务列表，确认没有多出第二套 Halo 后再启动。

```powershell
.\deploy\netease-api\init-secrets.ps1
docker compose --project-directory . -f compose.yaml -f deploy/netease-api/halo.compose.yaml config --services
docker compose --project-directory . -f compose.yaml -f deploy/netease-api/halo.compose.yaml up -d --build --wait halo228 netease-bridge
```

首次执行会在插件根目录生成 Git 已忽略的 `.netease-secrets/`。再次运行保留已存在的有效文件。Windows 脚本取消该目录继承的访问权限，授权给当前目录所有者、系统和管理员组。Linux 或 macOS 请将第一条命令改为 `node deploy/netease-api/init-secrets.cjs`。启动前核对 [Linux 文件权限](../../docs/deployment.md#linux-文件权限)和 [Compose 密钥挂载](https://docs.docker.com/compose/how-tos/use-secrets/)。正式站点需为控制台配置 HTTPS。

| 文件 | 用途 |
| --- | --- |
| `storage.key` | 仅挂载到 Halo。与数据库分开保管和备份。丢失后需恢复原密钥或解绑后重新扫码。 |
| `bridge.token` | Halo 和授权服务之间的访问令牌。轮换时同时更新两端并重建容器。 |
| `bridge.crt`、`bridge.key` | 服务证书和私钥，私钥仅挂载到授权服务。证书有效期 825 天，到期前备份并移出该文件对，重新执行初始化并重建两端容器。保留 `storage.key`。 |

### 绑定的生命周期

- 只支持一个站点账号。二维码最多有效两分钟，登录挑战仅保存在当前插件进程的内存中。二维码和轮询会话限发起管理员使用。多实例部署需保证扫码期间的请求落到同一实例。
- 手机确认后由服务端验证账号 ID。绑定信息、登录 Cookie 和音乐快照经 AES-256-GCM 加密后写入 Halo Secret `plugin-netease-music-account`。控制台单独返回账号状态和管理员可查看的快照。前端不会收到 Cookie 和存储密钥。
- 打开页面只读取本地记录。手动检查和同步会访问上游。登录明确失效、已存凭据对应其他账号或上游身份相互矛盾时，会清除凭据与快照、关闭公开和调度，保留原账号身份供重新授权。连接失败保留原记录。重新扫码仅接受原账号。
- M6 需要用同版本服务重建 `netease-bridge`。原 `/sync` 兼容旧版插件，新版可附带最近播放、实时月报与上月报告。`/backfill` 仅从已验证的绑定读取指定月份的分日汇总。两个接口均仅限私有网络与服务令牌访问。
- M7 在原有歌曲榜请求中提取歌手 ID 和姓名。启用新版服务后，插件在原定同步时间自动取得结构化歌手信息。已有快照可按本地曲目 ID 关联，详见[常听歌手与每日听歌统计](../../docs/statistics.md)。
- M9 增加私有接口 `/footprints`。需重建同版本的 `netease-bridge`，保留密钥与原挂载。只在管理员点击「同步历年足迹」时验证绑定并读取网易云年度足迹，仅返回年份、播放量原值、时长原值。不会额外拉取最近播放或替换月报。详见[年度听歌报告](../../docs/annual.md)。
- [历史与最近播放](../../docs/history.md)独立加密保存在 Halo 工作目录，解绑时默认私密封存，可选择彻底删除。
- 解除绑定会删除本站的账号 Secret 和其中的快照，取消尚未完成的扫码。不会代替用户在网易云端注销设备会话，也不会清除历史备份。建议卸载插件前在控制台先解绑。
- 自建服务依赖社区接口。请只使用自己管理且信任的主机。不要对授权链路启用请求体、请求头或网络调试日志。

## 私有同步

使用新版插件前，先按[原部署方式](../../docs/deployment.md#升级与恢复)重新构建 `netease-bridge`。它通过私有 `POST /sync` 处理同步，每轮先验证登录归属，再调用固定的个人资料、排行、歌单与喜欢的音乐接口。无需为控制台用户配置服务 URL。匿名容器和临时诊断页没有这个入口。

定时与手动任务在同一插件实例中互斥，更新使用 Halo 的资源版本。当前适合单实例 Halo 部署，多副本需额外协调避免重复向上游请求。每轮有超时限制，触发限流后停止该轮剩余请求。每个榜单最多 100 项，歌单每页 50 项、最多 20 页，喜欢的音乐最多 10000 个 ID。各类数据还有独立字节上限。超过限制时提示该类同步失败并保留原快照，不用不完整的前几页替换全量数据。

## 匿名服务启动和检查

在本目录执行以下命令。首次构建需要访问 Docker 镜像仓库和 npm，查询在线数据需要访问网易云。

```powershell
docker compose up -d --build --wait
docker compose ps
curl.exe http://127.0.0.1:13000/healthz
curl.exe http://127.0.0.1:13000/toplist
```

服务默认只发布到本机 `127.0.0.1:13000`，可通过环境变量 `NCM_PORT` 改端口。健康检查仅检查容器进程。请用榜单或用户资料接口确认上游网络和返回内容。

## 只读接口

以下均使用 GET。根路径 `/` 返回版本及路由列表。测试 UID 取自上游包内示例文档，返回内容取决于账号的公开范围。

| 示例 | 输出 |
| --- | --- |
| [健康状态](http://127.0.0.1:13000/healthz) | 本地服务状态、版本和运行模式 |
| [榜单目录](http://127.0.0.1:13000/toplist) | 榜单 ID、名称和更新频率 |
| [公开资料](http://127.0.0.1:13000/user/detail?uid=32953014) | 昵称、头像地址、等级、累计听歌数、听歌排行可见性 |
| [公开歌单](http://127.0.0.1:13000/user/playlist?uid=32953014&limit=5&offset=0) | 只保留上游明确标记为公开的歌单。支持 `limit` 1 至 100 和 `offset` 0 至 999999 |
| [一周排行](http://127.0.0.1:13000/user/record?uid=32953014&type=1) 和 [历史排行](http://127.0.0.1:13000/user/record?uid=32953014&type=0) | 有权限时分别读取 `weekData` 和 `allData`。权限不足时返回 403 |
| [登录状态](http://127.0.0.1:13000/login/status) | 只返回是否登录，默认匿名 |

13000 端口只接收上表列出的参数，忽略浏览器 Cookie 和认证头。没有登录、上传、播放、下载、写入及代理入口。请勿传入个人凭据。服务没有对外访问认证，不要直接发布到公网。

上游错误会转换为 HTTP 状态。400 表示参数错误，401 表示需要登录，403 表示无权读取，429 表示限流，502 表示上游错误或响应格式不符，504 表示在 12 秒内未收到结果。调用方应保留“无权限”和“有权限但列表为空”的区别。歌单首屏返回数可能超过 `limit`，应按请求的分页步长翻页，并按歌单 ID 去重。

## 扫码授权测试

在本目录单独启动 `account` 容器。它只监听本机端口 13001，默认不会随匿名服务启动。

```powershell
docker compose --profile account up -d --build --wait account
```

1. 用一个浏览器标签打开[本机扫码页](http://127.0.0.1:13001/)。请使用这个地址，页面会检查来源与端口。
2. 用网易云音乐 App 扫码。此操作通过第三方接口发起账号登录，请先核对手机上的登录提示再确认。二维码到期可在原页面重新生成。
3. 服务核对登录账号和资料归属，只对扫码账号执行预设的只读查询。页面逐项显示资料、歌单、排行、收藏、最近播放和听歌足迹的返回状态与条数。原 13000 端口保持匿名。
4. 检查完成后点击「清除结果」并关闭标签。取消测试会停止后续查询，已经发出的请求可能仍会完成。最后停止临时容器。

```powershell
docker compose --profile account stop account
```

该工具用于单次验证，不会将登录 Cookie 传给前端或保存为长期绑定。容器禁用日志，无宿主机目录挂载。15 分钟后服务端自动清除本轮结果。停止容器会清空内存与临时文件，不会主动注销网易云端的登录设备。

使用 Node.js 24 在本目录执行 `node --test test/account.test.cjs` 可离线测试账号一致性、扫码过期、取消、隐私和授权失效等场景，无需扫码。

## 复测和停止

```powershell
node smoke.mjs
docker compose stop
```

复测脚本使用 Node.js 24，通过本机服务向上游发起少量实时查询。输出只含状态、数量、字段检查和耗时。排行权限受限时，`outcome` 为 `access-denied`，`rankingDataVerified` 为 `false`。此时通过的是权限处理检查。不要将该脚本用作频繁的存活探测。

容器使用 `unless-stopped` 策略。停止后用 `docker compose up -d --wait` 恢复。同一个 Compose 网络中的客户端可使用 `http://netease-api:3000`。其他容器中的 `127.0.0.1` 指向其自身，独立的 Halo 测试站点还没有接入此网络。
