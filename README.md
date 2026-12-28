<div align="center">
  <img src="https://github.com/user-attachments/assets/b1840d40-8046-4a73-a48b-65f0832b6977" width="76" height="76" alt="网易云音乐档案标志">
  <h1>网易云音乐档案</h1>
  <p>在 Halo 博客里，分享最近听过的歌，回看一整年的听歌日历。</p>
  <p>
    <a href="./gradle.properties"><strong>v1.2.1</strong></a>
    <a href="./src/main/resources/plugin.yaml"><img alt="Halo 2.27.0 及以上" src="https://github.com/user-attachments/assets/4e850969-ab6f-4a48-9189-e7bb29d2bf09"></a>
    <a href="./build.gradle"><img alt="Java 21" src="https://github.com/user-attachments/assets/193b7309-05cf-4528-a1d3-4bdd767d5ea5"></a>
    <a href="./LICENSE"><img alt="GPL-3.0" src="https://github.com/user-attachments/assets/1e4324a2-22c3-4048-87d7-aab7b01743dd"></a>
  </p>
  <p>
    <strong><a href="https://isaca.cc/music">在线演示</a></strong> ·
    <a href="https://github.com/JoyXiyangyang/plugin-netease-music/releases">下载已发布版本</a> ·
    <a href="#安装与部署">快速安装</a> ·
    <a href="#手动部署与开发者说明">手动部署</a> ·
    <a href="#设置公开范围">公开范围</a> ·
    <a href="#主题与接口">主题与接口</a> ·
    <a href="#常见问题">常见问题</a> ·
    <a href="https://github.com/JoyXiyangyang/plugin-netease-music/issues">问题反馈</a>
  </p>
</div>

在 Halo 控制台用网易云音乐 App 扫码绑定账号，插件会把个人资料、排行、歌单和听歌记录同步到本站。你可以只在后台查看，也可以在 `/music` 分享一部分内容，或让主题在首页放一张「本周常听」歌单。

> [!IMPORTANT]
> **安装插件后，还要在服务器上部署一次私有授权服务 `netease-bridge`，才能扫码和同步。** [快速安装](#安装与部署) · [检查已有服务](./docs/deployment.md#先查现状)

**[打开演示站](https://isaca.cc/music)** 查看实际效果。页面布局和可见栏目由站点主题与公开设置决定。下面的截图均来自使用模拟数据的测试站。

![内置音乐档案页，展示唱片插画、最近播放、听歌日历和历史趋势](https://github.com/user-attachments/assets/996410a3-535b-4110-8a63-e4f37824a3b8)

<details>
<summary>查看手机深色模式、年度听歌报告和 Halo 管理界面</summary>

#### 手机深色模式

<img src="https://github.com/user-attachments/assets/327fdbaa-feea-4e5f-b213-30db4d03cfde" width="310" alt="手机上的深色音乐档案页，显示最近播放列表">

#### 年度听歌报告

![访客可见的年报示例，包含活跃天数、数据覆盖范围与每月收听](https://github.com/user-attachments/assets/fd6fcb51-b33d-4db5-991d-07e8d05f713d)

#### Halo 控制台

![示例账号在 Halo 控制台中的同步周期、快照和年度听歌报告](https://github.com/user-attachments/assets/ebea4445-a836-4d9f-a7cf-43f8a8c313ec)

</details>

## 功能一览

| 功能 | 可以做什么 |
| --- | --- |
| 账号与同步 | 扫码绑定一个站点账号，检查登录状态，手动更新或按周期自动同步 |
| 资料与歌单 | 展示昵称、头像、等级、累计听歌数、喜欢的音乐，分别查看自建与收藏的公开歌单 |
| 歌曲与歌手排行 | 切换一周排行和历史排行。按近 7、30、90 天、指定月份或全部本地记录查看常听歌手 |
| 最近播放 | 按北京时间倒序查看已获取的曲目，单独控制访客能否看到播放时间 |
| 每日统计 | 查看某天的记录次数、不同歌曲、已识别歌手和报表时长原值，按月补录历史汇总 |
| 日历与趋势 | 从月历或全年热力图查看活跃日期，在后台比较近 7、30、90、365 天或自选时段的变化 |
| 年度报告 | 回看活跃天数、每月收听、24 小时分布、歌曲与歌手榜单，另可手动同步网易云历年足迹 |
| 页面与主题 | 自带适配手机和桌面的 `/music` 模板，跟随系统切换深浅色。支持主题覆盖、公开 REST API 和 Finder |

插件通过社区接口读取本人授权的数据，仅展示音乐资料和统计，不提供音频、播放地址或下载功能。

## 安装与部署

### 1. 在 Halo 安装插件

在 [Halo 应用市场](https://www.halo.run/store/apps/app-orlmgsnw)安装「网易云音乐档案」，或下载 [v1.2.1 插件 JAR](https://github.com/JoyXiyangyang/plugin-netease-music/releases/download/v1.2.1/plugin-netease-music-1.2.1.jar)，在「系统 → 插件 → 安装 → 本地上传」中安装并启用。已经装好的用户从第 2 步开始。以前成功扫码过？先点「检查登录状态」，检查成功就可以直接同步，**不用重装**。

### 2. 在服务器上运行一次安装命令

适用于 Linux 上由 Docker Compose 管理的单个 Halo 站点，含符合条件的 1Panel 安装。先备份站点，打开服务器终端，用管理员账号（root）执行。安装时 Halo 会短暂重启。**下面两种方式只选一种。**

> 以下两种方式都使用 [v1.2.1 安装器](https://github.com/JoyXiyangyang/plugin-netease-music/releases/download/v1.2.1/halo-netease.pyz)。已有正常运行的授权服务时，无需重复安装。

**方式一 · 服务器能访问 GitHub**

复制下面这一行到服务器终端执行。命令会下载并校验安装文件，校验失败会停止。

```bash
(f=$(mktemp) && trap 'rm -f -- "$f"' EXIT && curl -fsSL --proto '=https' 'https://github.com/JoyXiyangyang/plugin-netease-music/releases/download/v1.2.1/halo-netease.pyz' -o "$f" && echo "defe908971706cbfbffef66d3bfcc9dbcce17807587f56406b05f74dea67b67b  $f" | sha256sum -c - && python3 -I "$f")
```

**方式二 · 服务器不能访问 GitHub**

在能访问 GitHub 的电脑上下载 [halo-netease.pyz](https://github.com/JoyXiyangyang/plugin-netease-music/releases/download/v1.2.1/halo-netease.pyz)，可用 [SHA256SUMS](https://github.com/JoyXiyangyang/plugin-netease-music/releases/download/v1.2.1/SHA256SUMS) 核对文件。把文件原样上传到服务器，例如通过 1Panel 的文件管理上传到 `/root`。在文件所在目录打开终端，执行下面这一行。无需解压，也不要把它上传到 Halo 插件管理页。

```bash
python3 -I halo-netease.pyz
```

两种方式使用同一个安装器。核对终端显示的站点，确认备份后输入 `yes`。看到「部署已完成」即可回到 Halo。若提示无法识别站点，请停下并查看[手动部署说明](./docs/deployment.md#手动部署与开发者说明)，不要删除原有目录或密钥。

> 服务器需有 Python 3.8+、OpenSSL 和 Docker Compose 2.24+。方式二省去了服务器访问 GitHub 的步骤。首次构建仍需访问 Docker 镜像仓库和 npm，同步时需要能连接网易云。

### 3. 回到 Halo 扫码

1. 打开 **内容 → 音乐档案**，点击「扫码绑定」。用网易云音乐 App 扫码，核对手机上的登录提示并确认。
2. 点击「检查登录状态」，确认账号无误。在「本地快照」点击 **立即同步**，查看更新时间和结果。
3. 想自动更新时，选择「同步周期」并点击「保存周期」。默认仅手动同步。

首次绑定后内容默认私密。只想自己查看，到这里就可以了。要让访客访问 `/music`，继续设置公开范围。

## 设置公开范围

进入 **内容 → 音乐档案 → 设置公开范围**。每行是一类数据，每列决定谁能通过哪个入口读取。三个入口各有 20 个基础选项，彼此独立。

| 勾选哪一列 | 在哪里看到 | 适合的场景 |
| --- | --- | --- |
| 档案页 | 访客打开本站 `/music`，由内置模板或主题的 `music.html` 渲染 | 只想给博客加一个音乐页面，选这一列即可 |
| REST API | 允许匿名 GET 请求读取相应 JSON | 给独立前端、应用或自写组件取数。勾选后不会自动出现页面模块 |
| Finder | Halo 主题模板可调用 `neteaseMusicFinder` | 在首页、侧栏或其他页面展示音乐数据，需要主题实际调用 |

**第一次建议只分享一周排行。** 在「一周排行」这一行只勾「档案页」，点击「保存公开范围」，核对新增清单后点击「确认公开」。用无痕窗口打开本站 `/music`，确认出现榜单，再把 `/music` 添加到博客导航。此时未获授权的 REST 周榜仍返回 `404`，Finder 也取不到周榜。

| 你希望访客看到 | 在同一列勾选 |
| --- | --- |
| 最近听过哪些歌，隐藏准确时间 | 只勾「最近播放」，保持「具体播放时间」关闭 |
| 带播放次数和封面的周榜 | 一周排行、排行播放次数、歌曲与歌单封面 |
| 每天的活跃程度，隐藏当天曲目 | 听歌日历与热力图、历史趋势图，保持「每日曲目」关闭 |
| 从日历点进日期查看明细 | 听歌日历与热力图、每日听歌统计、每日曲目。需要具体时间时另行勾选 |
| 只显示喜欢的歌曲总数 | 只勾「喜欢的歌曲数」。开放喜欢列表也会透露数量和歌曲 ID |

**年报另有四个详情选项。** 勾选「档案页 → 年度听歌报告」后，在表格下方按需选择「每月收听与覆盖天数」「24 小时收听分布」「年度歌曲与次数」「年度歌手与次数」。四项默认关闭，表头全选也不会开启。授权适用于所有年份。REST API 和 Finder 的年报仅提供年度汇总。

取消勾选并保存即可撤回。清空某列只会关闭该入口。若使用页面缓存、CDN 或反向代理，还应清理对应缓存。访客已经保存的副本无法收回。详见[字段清单与公开边界](./docs/public-music.md#管理员配置)。

## 同步与历史记录

「立即同步」会请求网易云，更新个人资料、周榜、历史榜、公开歌单、喜欢的音乐以及可用的最近播放和月报。「刷新快照」只重新读取本站数据。访客浏览档案页、请求 API 或使用主题 Finder 都不会触发同步。

同步周期可选每 15 分钟、30 分钟、1 小时、6 小时或每天。「每分钟」仅用于短时测试。

- **快照更新失败时**，临时网络故障、限流或格式异常会保留上次成功的快照。同步成功的空榜会替换旧榜。网易云明确拒绝资料、一周排行、历史排行、歌单或喜欢的音乐时，插件清除对应的快照并撤回三个入口的相关授权。
- **听歌历史更新失败时**，如果账号登录仍有效，仅最近播放或月报被拒绝，已有历史与公开授权会保留。旧记录及据此计算的歌手榜、趋势和年报仍可能按原授权展示。需要停止分享时，请在「设置公开范围」逐列撤回相关项目。歌曲的「历史排行」与逐次播放记录分开处理。
- **补录往月数据时**，打开「最近播放 → 历史管理与补录」，选择起止月，点击「补录汇总」。每批最多 12 个月，重复补录同一天会更新已有值。补录能补齐可用的分日报表，无法还原逐首曲目和播放时间。
- **回看某一年时**，在「年度听歌报告」切换年份。「刷新报告」读取本地历史。需要对照网易云的历年汇总时，点击「同步历年足迹」。足迹、分日报表和本站采集的播放记录分别显示。
- **管理明细时**，默认保留含今天在内的 90 个自然日，可以改为 30、90、180、365 天或永久。明细过期后仍保留日汇总和年度统计。延长保留期无法找回已清理的记录。

### 怎样理解统计结果

日期按北京时间（UTC+8）划分。网易云可能合并同一首歌的重复播放，定时同步也可能错过部分记录。因此「已记录次数」只统计本站实际取得的记录。年度报告用「至少有多少天听了音乐」表示可确认的活跃天数，同一天有多种来源也只计一次。

如果某天有分日报表却没有播放明细，日历可能有颜色，点进去却没有曲目。这时可以查看覆盖说明，区分只有报表、明细已过期、数据缺失和待结算。报表时长单位尚未确认，插件保留原值，不换算成分钟。公开日历和趋势图只展示相对强度。

| 想进一步了解 | 参考文档 |
| --- | --- |
| 去重、按月补录、明细保留、封存与删除 | [最近播放与历史管理](./docs/history.md) |
| 合唱如何计数，歌曲榜和本地歌手榜为何会有差异 | [常听歌手与每日听歌统计](./docs/statistics.md) |
| 热力图色阶、趋势指标、缺失日期和对比方式 | [听歌日历与历史趋势](./docs/insights.md) |
| 每月覆盖、小时分布、年度排行和网易云足迹 | [年度报告与统计口径](./docs/annual.md) |

## 主题与接口

### 独立页面与主题适配

`/music` 自带[页面模板](./src/main/resources/templates/music.html)和[样式、唱片插画](./src/main/resources/static/music/)，默认无需修改主题。栏目和导航会随档案页授权变化。页面里的唱片是装饰插画，不代表账号正在播放音乐。

- 在对应分类已开放时，`/music?tab=week` 查看周榜，`/music?tab=all&page=2` 查看历史排行第二页，`/music?group=collected` 查看收藏歌单。
- 主题提供 `templates/music.html` 时优先使用主题模板。模板变量 `music` 已按「档案页」一列过滤，渲染它无需额外开放 Finder 或 REST API。
- 使用 **氢·简 1.0.1** 可参考[适配模板和样式](./deploy/hydro-minim/templates/)。先备份主题中的同名文件，再按[主题合并步骤](./docs/release.md#氢简主题)更新 `templates/music.html` 和 `templates/assets/music-hydro.css`。安装 JAR 不会改写主题文件。

### 公开 REST API

基础路径为 `/apis/api.netease-music.halo.run/v1alpha1`。所有公开接口使用 GET，允许匿名读取管理后台 **REST API** 列已授权的数据，无需提交网易云 Cookie 或 Halo 管理凭据。

| 资源 | 相对路径 | 常用参数 |
| --- | --- | --- |
| 个人资料 | `/profile` | 返回已开放的资料字段 |
| 听歌排行 | `/tracks/top` | `period=week` 或 `period=all` |
| 喜欢的音乐 | `/tracks/liked` | `page=1&size=20` |
| 公开歌单 | `/playlists` | `type=created` 或 `type=collected` |
| 最近播放 | `/recent` | `page=1&size=8` |
| 常听歌手 | `/artists` | `period=90d&page=1` |
| 每日统计、每日曲目 | `/daily`、`/day-tracks` | `date=2025-12-01`，省略时查询今天 |
| 日历、趋势 | `/calendar`、`/trends` | `metric=music`、`plays`、`songs` 或 `artists` |
| 年度汇总 | `/annual` | `year=2025`，省略时查询今年 |

在本地测试站为 **REST API** 勾选「一周排行」并保存后，可用下面的命令读取前五首。其他站点请替换域名和端口。

```bash
curl -i "http://127.0.0.1:18090/apis/api.netease-music.halo.run/v1alpha1/tracks/top?period=week&page=1&size=5"
```

成功时响应包含 `tracks`、`page`、`size`、`total` 和 `updatedAt`。每首歌包含 `rank`、`title`、`artists`，前端应允许 `playCount` 和 `cover` 缺省。参数错误可能返回 `400`，未获授权或无可用快照时返回 `404`。

### 主题 Finder

如果只想在首页展示周榜前五首，可以只在 **Finder** 列勾选「一周排行」。将以下 Thymeleaf 片段放入已启用插件的主题模板。无可用结果时隐藏整个区块。

```html
<th:block th:with="weekly=${neteaseMusicFinder.getTopTracks('week', 1, 5)}">
  <section th:if="${weekly != null and !weekly.tracks.isEmpty()}">
    <h2>本周常听</h2>
    <ol>
      <li th:each="track : ${weekly.tracks}">
        <span th:text="${track.title}"></span> · <span th:text="${track.artists}"></span>
      </li>
    </ol>
  </section>
</th:block>
```

完整的[页面参数、REST 响应字段、Finder 方法与模板变量](./docs/public-music.md)包含各类分页限制、日期格式和授权依赖。主题输出也可能被访客和缓存服务保存，请只开放愿意分享的内容。

## 数据保管与升级

| 保存位置 | 内容及注意事项 |
| --- | --- |
| Halo Secret `plugin-netease-music-account` | 加密保存绑定信息、登录凭据和快照。只向可信管理员分配「管理音乐账号」角色模板 |
| Halo 工作目录下的 `plugin-data/plugin-netease-music/history-v1/` | 按账号加密保存听歌历史。请确保目录可写，随工作目录备份，避免映射为静态资源 |
| 项目根目录下的 `.netease-secrets/` | 包含 `storage.key`、`bridge.token`、`bridge.crt` 和 `bridge.key`。与数据库分开备份，切勿提交到仓库或随问题报告上传 |

**升级前**，先备份数据库、工作目录、原密钥、旧版插件和部署配置。使用新版本的部署文件重建 `netease-bridge`，保留原项目名、挂载路径和密钥，再在控制台上传新版 JAR。刷新后台，核对绑定、历史、同步周期和三列授权，最后用无痕窗口检查访客页面。

从 1.2.0 升级到 **1.2.1** 会保留原账号、历史和授权。新版本复用历史索引，修正跨日记录、补录状态与公开历史接口的错误码。详见[升级说明](./docs/release.md)。

从 1.1.1 升级至 1.2.0 会保留原来的公开范围，四项年报详情默认关闭。若要回退，先清空这些详情并保存。使用自定义主题模板时请一并检查模板版本。完整步骤见[安装、升级与回退](./docs/release.md)。

**登录失效或主动解绑** 时请注意以下差别。

- 确认登录失效或身份异常后，插件会清除凭据和快照，暂停同步并关闭公开入口，私密封存历史。用原账号重新扫码后，可查看保留期内的明细和已有汇总。请重新同步并设置周期和公开范围。
- 主动解绑时可选择封存或永久删除当前账号的历史。封存期间仍按原期限清理明细。更换账号需要先解除原绑定。
- 永久移除前，请在后台按需删除历史并解绑，再停用和卸载。卸载不会清理已有备份，也不会替你注销网易云端的设备会话。

## 常见问题

| 现象 | 建议检查 |
| --- | --- |
| 启用插件后找不到菜单 | 刷新控制台，确认插件已启用，当前用户拥有「管理音乐账号」权限 |
| 扫码失败或提示授权服务未就绪 | 按[部署自查](./docs/deployment.md#先查现状)确认容器状态，再检查[网络、密钥挂载和证书](./docs/deployment.md#故障排查)。二维码过期后重新生成 |
| 后台有数据，`/music` 却返回 404 | 检查「档案页」列是否已确认公开至少一项有快照的主数据。仅勾选封面、次数或具体时间无法生成页面 |
| 页面有周榜，接口却返回 404 | 周榜还需在 REST API 列单独授权。主题使用 Finder 时检查 Finder 列 |
| 年报只有汇总，缺少榜单或小时图 | 检查档案页下方四项年报详情、主题模板版本以及该年是否有播放记录。单靠月报无法推算曲目或时段 |
| 更新后页面样式没变化 | 检查主题是否有同名模板覆盖，确认本地 CSS、SVG 可访问，并刷新主题和代理缓存 |
| 迁移后无法读取绑定信息 | 核对原始 `storage.key` 与数据库是否匹配，同时恢复历史目录。新生成的密钥无法读取旧数据 |

## 手动部署与开发者说明

已完成快速安装的用户可以跳过本节。已有站点请先看[手动接入教程](./docs/deployment.md#手动部署与开发者说明)。手动部署和自动安装选择一种即可。使用安装器的站点请按[安装器维护说明](./docs/deployment.md#安装器维护)处理重建和备份。

### 准备环境

| 环境 | 要求 |
| --- | --- |
| Halo | 单实例，最低 2.27.0。项目在 2.27.0 和 2.28.0 上做过安装与兼容测试 |
| 部署工具 | Docker Compose v2、Node.js 24、支持 `-addext` 的 OpenSSL。正式站点的控制台应使用 HTTPS |
| 从源码构建 | 额外准备 JDK 21 和 npm，将 `JAVA_HOME` 指向 JDK 21。项目已配置 Gradle Wrapper 9.4.0 和 pnpm 10.33.0 |
| 账号 | 能用网易云音乐 App 扫码确认的本人账号，以及有权管理插件和音乐账号的 Halo 用户 |

### 准备插件和部署文件

**首次安装**建议下载 [v1.2.1 完整部署包](https://github.com/JoyXiyangyang/plugin-netease-music/releases/download/v1.2.1/plugin-netease-music-1.2.1.zip)和 [SHA256SUMS](https://github.com/JoyXiyangyang/plugin-netease-music/releases/download/v1.2.1/SHA256SUMS)。按发行说明核对校验值后解压，在解压目录继续部署私有授权服务，无需编译。

已部署同版本私有授权服务的站点可单独下载 [插件 JAR](https://github.com/JoyXiyangyang/plugin-netease-music/releases/download/v1.2.1/plugin-netease-music-1.2.1.jar)。在 Halo 控制台打开「系统 → 插件 → 安装 → 本地上传」，只选择 JAR 并启用插件。GitHub 自动生成的 Source code 压缩包仅含源码。

<details>
<summary>从源码构建插件和完整部署包</summary>

在终端执行以下命令。首次构建会下载依赖。已有本版源码时，进入项目目录后直接执行构建命令。

```bash
git clone --branch v1.2.1 https://github.com/JoyXiyangyang/plugin-netease-music.git
cd plugin-netease-music
./gradlew clean releaseBundle
```

Windows PowerShell 将最后一条换成 `.\gradlew.bat clean releaseBundle`。构建成功后可直接在项目根目录继续部署。

| 产物 | 用途 |
| --- | --- |
| `build/libs/plugin-netease-music-1.2.1.jar` | 在 Halo 控制台上传 |
| `build/distributions/plugin-netease-music-1.2.1.zip` | 包含 JAR、部署配置、文档和源码，可复制到目标主机部署 |
| `build/distributions/SHA256SUMS` | 核对 JAR 和完整 ZIP 的 SHA-256 校验值 |

</details>

### 部署私有授权服务

按站点情况选择下面一种方式。服务通过专用 Docker 网络与 Halo 通信。只有 Halo 需要对外提供访问，**请勿向公网映射 `13002` 端口**。

#### 已有 Halo 站点

1. 备份数据库、Halo 工作目录和原编排配置。按[准备部署包](./docs/deployment.md#准备部署包)初始化密钥并核对权限。已有密钥的站点沿用原文件。
2. 按[已有站点教程](./docs/deployment.md#已有站点)单独构建并启动 `netease-bridge`。在原 Halo 服务中追加专用网络和三个只读文件挂载，保留原来的数据库、网络和数据卷。
3. 检查容器健康状态、网络成员和挂载。Halo 在专用网络中访问 `https://netease-bridge:13002`。继续[绑定账号](./docs/deployment.md#绑定账号与公开页面)。

已有站点无需启动下面的示例站点。项目中的匿名查询服务和一次性扫码测试页也无需启动。

#### 全新本地测试站

以下命令创建独立的 Halo 2.28.0 测试站和授权服务。请在独立目录中操作，避免复用正式站点的密钥或数据卷。Linux 请在初始化后、启动前核对[文件权限](./docs/deployment.md#linux-文件权限)。完整步骤见[本地试用](./docs/deployment.md#本地试用)。

```bash
node deploy/netease-api/init-secrets.cjs
docker compose -p halo-music --project-directory . -f deploy/netease-api/standalone.compose.yaml -f deploy/netease-api/halo.compose.yaml up -d --build --wait halo228 netease-bridge
```

Windows PowerShell 将第一条换成 `.\deploy\netease-api\init-secrets.ps1`。打开 [本机 Halo 安装向导](http://127.0.0.1:18090/)，设置站点信息和管理员。容器刚启动时，可能需要稍等片刻才能访问。

停止测试站并保留数据卷可执行以下命令。切换 Halo 版本或端口请参考[本地站点说明](./docs/release.md#全新本地站点)。

```bash
docker compose -p halo-music --project-directory . -f deploy/netease-api/standalone.compose.yaml -f deploy/netease-api/halo.compose.yaml stop
```

## 开发与测试

快速安装器使用 Python 标准库打包。执行 `python3 deploy/installer/build.py` 生成 `build/distributions/halo-netease.pyz`，用 `python3 -B deploy/installer/test_install.py` 测试。打包与发布检查见[安装器维护](./docs/deployment.md#安装器维护)。

后端使用 Java 21 和 Halo 插件 API，控制台使用 Vue 3、TypeScript 和 Vite，私有授权服务基于 Node.js。以下命令在仓库根目录执行，Windows 使用 `.\gradlew.bat` 代替 `./gradlew`。

| 命令 | 用途 |
| --- | --- |
| `./gradlew check` | 运行后端测试、Java 格式检查、控制台单元测试和授权服务离线测试 |
| `./gradlew build` | 执行检查、前端类型检查与打包，生成插件 JAR |
| `./gradlew releaseBundle` | 构建 JAR、完整交付 ZIP 和校验清单 |
| `./gradlew haloServer` | 通过 Halo DevTools 启动开发站点，需要 Docker |
| `./gradlew reloadPlugin` | 在另一终端重新加载开发插件 |
| `node --test deploy/netease-api/test/*.test.cjs` | 单独运行授权服务的离线测试，无需扫码 |

开发工作目录为 `workplace/`。请与正式站点隔离。需要验证真实扫码和同步时，使用前面的[全新本地测试站](#全新本地测试站)配置专用网络与密钥。

| 目录 | 内容 |
| --- | --- |
| [src/main/java](./src/main/java/local/halo/neteasemusic/) | 账号与同步、历史存储、数据统计、页面路由、REST 和 Finder |
| [src/main/resources](./src/main/resources/) | 插件清单、权限、内置模板与静态资源 |
| [ui/src](./ui/src/) | Halo 控制台菜单、账号管理、快照展示与公开范围 |
| [deploy/netease-api](./deploy/netease-api/) | 授权服务、Compose 配置、密钥初始化与离线测试 |
| [src/test/java](./src/test/java/) 与 [ui/src/__tests__](./ui/src/__tests__/) | 后端与控制台测试 |
| [docs](./docs/) | 部署、历史、统计、年报和主题接入说明 |

## 反馈与贡献

欢迎通过 [GitHub Issues](https://github.com/JoyXiyangyang/plugin-netease-music/issues) 报告问题或提出建议，也欢迎提交 Pull Request。报告问题时请附上 Halo、插件与主题版本、部署方式、复现步骤、预期结果和脱敏后的报错信息。请勿附上登录二维码、Cookie、授权请求头、密钥、完整账号响应或私人听歌记录。

## 致谢与许可

感谢 [Halo](https://github.com/halo-dev/halo) 和社区项目 [NeteaseCloudMusicApi](https://www.npmjs.com/package/NeteaseCloudMusicApi/v/4.34.1)。本项目为社区开发的 Halo 插件，与网易云音乐官方无隶属关系。第三方接口可能变更、限流或停止服务，请仅使用自己有权访问的账号和数据。

本项目采用 [GNU General Public License v3.0](./LICENSE)。
