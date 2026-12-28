# 音乐档案的公开数据与主题接入

适用于 `plugin-netease-music 1.2.1`，兼容 Halo 2.27.0 和 2.28.0。

## 管理员配置

在「控制台 → 内容 → 音乐档案 → 设置公开范围」按行选择字段，按列选择入口。新增公开操作会列出变更内容，确认后生效。撤回某项授权只需取消相应勾选并保存。三个入口相互独立，主题作者应把 Finder 输出视为访客可见。

| 选项 | 公开内容 |
| --- | --- |
| 昵称、头像、网易云等级、累计听歌数 | 四个独立的资料字段。未开启的字段不会出现在公开响应中 |
| 一周排行、历史排行 | 分别控制两种排行，保留上游顺序，包含排名、曲名、歌手和更新时间 |
| 排行播放次数 | 仅影响已公开的排行。上游未给出次数时省略 |
| 自建公开歌单、收藏公开歌单 | 分开授权。只包含上游明确标为公开的歌单 |
| 喜欢的歌曲数 | 在资料中显示总数，不包含歌曲 ID |
| 喜欢的歌曲列表 | 列表会公开歌曲 ID 和总数。已有快照中能匹配到的歌曲同时显示名称和歌手，无匹配时提供网易云链接。不会附带排行名次或播放次数 |
| 歌曲与歌单封面 | 仅影响已公开列表的封面地址。头像与封面开启后，访客的浏览器可能向网易云图片服务器请求图片 |
| 最近播放 | `recent`，按最近顺序列出曲名和歌手，含记录总数 |
| 具体播放时间 | `playTime`，仅为同一列已公开的最近播放、每日曲目附加时间。单独勾选没有输出 |
| 常听歌手排行 | `artists`，公开排名、歌手、次数和观测天数 |
| 每日听歌统计 | `daily`，单日可用的汇总数值和覆盖说明 |
| 每日曲目 | `dayTracks`，公开所选日期、曲名和歌手。即使关闭具体时间，仍可判断播放日期和顺序 |
| 日历与热力图 | `calendar`，公开每天各指标的相对强度 |
| 历史趋势 | `trends`，公开所选时段各指标的相对变化 |
| 年度听歌报告 | `annual`，公开年度汇总和可用天数，不包含每日明细、排行或收听时段 |

从 1.2.0 起，在「档案页」列勾选「年度听歌报告」后，表格下方会出现四个独立选项。每月收听与覆盖天数、24 小时收听分布、年度歌曲与次数、年度歌手与次数分别确认，适用于所有年份。默认关闭，表头全选不会开启它们。取消档案页年报并保存会同时关闭这四项。REST 和 Finder 仍只公开汇总。歌曲和歌手按年汇总，最多各 10 条，可能来自已过期明细的统计。开启小时分布会透露收听习惯，不会提供某次播放的准确时间。

基础表格每列 20 项。三列分别对应档案页、REST 和 Finder，最后 8 行合计新增 24 项授权。初装默认全部关闭。从 1.0.0 升级保留原有授权，新增项目全部关闭。0.3 版若已开启周榜，升级后保留 REST 和 Finder 的一周排行及播放次数权限。独立档案页默认关闭。列表自身包含条数，若不希望他人获知喜欢的歌曲数量，请同时关闭喜欢列表。

## 同步失败与公开范围

模板、REST 和 Finder 只读取通过对应授权的本地数据。访客请求不会触发远程同步。网络超时、限流等临时故障发生后，上次成功的快照仍可按原授权展示。

| 情况 | 已保存的数据与授权 |
| --- | --- |
| 上游明确拒绝资料、一周排行、历史排行、歌单或喜欢的音乐 | 清除对应快照，撤回三个入口的相关授权。访问恢复后需重新同步并确认公开 |
| 登录仍有效，最近播放或月报请求被拒绝 | 保留旧记录、汇总和原授权，明细照常按保留期清理。已授权的歌手榜、日历、趋势和年报等仍可使用已有数据 |
| 历年足迹同步失败 | 失败结果不能证明账号已失效。旧汇总可能继续参与已授权的年报展示 |
| 检查或同步确认登录失效、账号身份不符 | 清除凭据和快照，停止公开与定时同步，历史私密封存。原账号重新授权后需重新设置公开范围 |

「历史排行」是网易云提供的歌曲榜单。单独关闭该榜单不会关闭「最近播放」等历史栏目。若要停止展示已有历史，请在「设置公开范围」逐列取消相关栏目和衍生统计并保存。

无法解密的数据不会交给访客。管理员撤回公开权限后，新请求立即使用新规则。页面与接口发送 `Cache-Control: no-store`，若另有页面缓存、反向代理缓存或主题缓存，应同步清理。已被访客保存的副本无法远程撤回。

## 独立页面

`/music` 默认使用插件内置模板。至少需要有一项已公开且同步成功的资料、列表或听歌记录。仅勾选播放次数、播放时间或封面不会生成主体内容。没有可用内容、分类未授权、请求页码不存在时返回 404。列表同步成功且为空时显示空状态。

自 1.1.1 起，内置页按实际授权生成目录和栏目。最近播放每页 8 条，时间需单独授权。听歌日历和趋势共用指标，切换月份或趋势时段会保留另一项选择。趋势截至今天，和日历月份无关。仅在开放每日统计或每日曲目时，日历中的日期才可跳转到当日详情。

浅色与深色跟随系统。样式表和装饰性唱片插画由本站的 `/plugins/plugin-netease-music/assets/music/` 提供，插画不表示当前播放，也不需要头像或封面授权。页面不依赖客户端脚本。主题已有 `templates/music.html` 时仍优先渲染主题模板，使用自定义布局的站点可以参考新版模板自行适配。

| 页面参数 | 取值 |
| --- | --- |
| `tab` | `week`、`all` 或 `liked`，默认使用第一个已开放的分类 |
| `group` | `created` 或 `collected`，默认使用第一个已开放的分类 |
| `page` | 歌曲页码，从 1 开始，每页 12 条 |
| `listPage` | 歌单页码，从 1 开始，每页 8 条 |
| `date`、`month`、`year` | 每日详情、月历和年报分别用 `YYYY-MM-DD`、`YYYY-MM` 和 `YYYY` |
| `metric`、`days` | 图表指标见下表。趋势可选最近 7、30、90、365 天，默认 30 天 |
| `recentPage`、`dayPage`、`artistPage` | 最近播放和每日曲目每页 8 条，近 90 天常听歌手每页 10 位 |

例如 `/music?tab=all&page=2&group=collected` 展示历史排行第二页和收藏歌单。

## 公开 REST API

请求前缀为 `/apis/api.netease-music.halo.run/v1alpha1`。所有请求使用 GET，无需携带用户凭据。以下 URL 可直接追加到前缀。

| URL | 响应字段 |
| --- | --- |
| `/profile` | `updatedAt` 和已授权的 `nickname`、`avatar`、`level`、`listenSongs`、`likeCount` |
| `/tracks/top?period=week&page=1&size=10` | `tracks` 中每项含 `rank`、`title`、`artists`，可选 `playCount` 和 `cover`。历史排行用 `period=all` |
| `/tracks/liked?page=1&size=20` | `tracks` 中每项含字符串 `songId`，可选 `title`、`artists`、`cover` |
| `/playlists?type=created&page=1&size=8` | `items` 中每项含字符串 `id`、`title`、`owned` 和可用的 `trackCount`、`cover`。收藏列表用 `type=collected` |

以上列表均带 `page`、`size`、`total` 和 `updatedAt`。时间戳为 Unix 毫秒，页面按北京时间显示。排名是整个周期内的原始序号。页码允许 1 至 10000，每页允许 1 至 100 条。省略页码从第 1 页开始，排行默认 100 条，喜欢和歌单默认 20 条。默认周期为 `week`，默认歌单类型为 `created`。

### 听歌记录和统计

日期按北京时间计算，限 2010 年起至今天。公开结果带 `coverage` 说明。缺失值省略，未确认单位的时长保留原值。按记录统计的数据只代表已获取的部分，日汇总可能保留已过期明细的计数。具体口径见[每日统计](./statistics.md)和[年度报告](./annual.md)。

| URL | 响应字段 |
| --- | --- |
| `/recent?page=1&size=20` | `tracks` 仅含 `title`、`artists` 和获授权时的 `playedAt`。另含 `total`、`page`、`size`、`expired` |
| `/day-tracks?date=2025-12-01&page=1&size=20` | 同上，附 `date`，默认今天。`expired` 为真时明细已过保留期 |
| `/artists?period=90d&page=1` | 周期支持 `7d`、`30d`、`90d`、`history`、`month`，指定月份用 `period=month&month=2025-12`。每页 10 位，超页取末页。`items` 含 `rank`、`name`、`plays`、`days` |
| `/daily?date=2025-12-01` | 默认今天。含 `date`、`recordedPlays`、`distinctSongs`、`knownArtists`、`musicDurationRaw` 以及受限、待结算、署名不完整标记 |
| `/calendar?period=2025-12&metric=music` | `period` 可为年或年月，默认本月。强度 0 至 4 级，按相对峰值的平方根分级 |
| `/trends?from=2025-01-01&through=2025-06-30&metric=music` | 起止日一起提供，含两端，最长 731 天。默认最近 30 天。峰值指数为 100 |
| `/annual?year=2025` | 默认当年。含 `year`、`from`、`through`、`activeDays`、`reportDays`、`recordedDays`、`provisionalDays`、`limitedDays`、`musicRaw`、`recordedPlays`、`distinctSongs`、`knownArtists`，有足迹时另列 `footprintPlaysRaw`、`footprintDurationRaw` |

`playedAt` 使用带北京时间偏移量的 ISO 日期时间。没有独立的时间查询接口。图表指标 `metric` 可选时长 `music`、记录次数 `plays`、去重歌曲 `songs` 或歌手 `artists`。两种图表均只返回相对值，`scale` 表示量程，`points` 按日期排列，每点有 `date`、`provisional`、`limited`，缺少数据时无 `value`。相对值仍可反映活跃日期和收听习惯。

- 200 表示已授权且有可用快照。
- 400 表示周期、歌单类型或分页参数不合法。
- 404 表示对应资源未授权、未绑定、登录失效或读取期间授权状态发生变化。
- 503 表示已授权的历史接口无法读取本地历史，例如加密文件损坏。响应体为空。管理员应检查存储挂载、文件权限和密钥备份，避免覆盖原文件。

1.2.1 在单实例内最多保留一份解析后的历史和按日索引。估算缓存预算取 JVM 最大堆的 20% 与 128 MiB 中的较小值。超预算时临时解析，下一次请求重新加载。此预算仅控制保留的快照，解析、查询和并发请求仍需额外堆空间。同步写入、换绑、解绑、保留期变更、文件替换或北京时间跨日会使旧快照失效。每次请求仍独立检查入口权限。

## 主题 Finder

模板名为 `neteaseMusicFinder`。下列方法与 REST 使用相同的返回结构，按照 Finder 列授权。未授权或无快照时没有结果，模板应做空值判断。

| 表达式 | 用途 |
| --- | --- |
| `neteaseMusicFinder.getProfile()` | 个人资料 |
| `neteaseMusicFinder.getTopTracks('week')` | 一周排行，兼容 0.3 版 |
| `neteaseMusicFinder.getTopTracks('all', 2, 10)` | 历史排行第二页 |
| `neteaseMusicFinder.getLikedTracks(1, 10)` | 喜欢的歌曲 |
| `neteaseMusicFinder.getPlaylists('created', 1, 8)` | 自建歌单，收藏使用 `'collected'` |
| `neteaseMusicFinder.getRecent(1, 20)` | 最近播放 |
| `neteaseMusicFinder.getDayTracks(null, 1, 20)` | 今日曲目 |
| `neteaseMusicFinder.getArtists('90d', null, 1)` | 近 90 天歌手排行 |
| `neteaseMusicFinder.getDaily(null)` | 今日汇总 |
| `neteaseMusicFinder.getCalendar(null, 'music')` | 本月日历 |
| `neteaseMusicFinder.getTrends(null, null, 'music')` | 近 30 天趋势 |
| `neteaseMusicFinder.getAnnual(null)` | 今年的汇总 |

以下 Thymeleaf 片段可放到主题的首页或侧栏。

```html
<div th:with="ranking=${neteaseMusicFinder.getTopTracks('week', 1, 5)}">
  <section th:if="${ranking != null}">
    <h2>本周常听</h2>
    <ol>
      <li th:each="song : ${ranking.tracks}">
        <span th:text="${song.title}"></span>
        <span th:text="${song.artists}"></span>
        <span th:if="${song.playCount != null}" th:text="|${song.playCount} 次|"></span>
      </li>
    </ol>
  </section>
</div>
```

## 覆盖默认模板

主题提供 `templates/music.html` 即可覆盖[插件内置模板](../src/main/resources/templates/music.html)。模板标识为 `plugin:plugin-netease-music:music`。页面变量 `music` 已按档案页列过滤，可直接使用，即使 Finder 列全部关闭也能工作。

- 1.2.0 及以上可通过 `music.listening.yearPage` 渲染年度报告。先判断年报是否存在。已授权时可读取 `months`、`hours`、`songs`、`artists`，未授权的字段为 null。只显示有数据的栏目。原有 `music.listening.annual` 字段继续提供年度汇总。
- 自定义模板需自行增加 `music.listening` 区域。先判断其非空，再分别判断 `recent`、`dayTracks`、`daily`、`artists`、`calendar`、`trends`、`annual` 是否可用。曲目的 `playedAt` 也可能为空。
- `music.profile` 为可选资料，`music.songs`、`music.lists` 为当前页的歌曲、歌单。
- `music.charts`、`music.groups` 为可访问分类，包含 `key`、`label`、`total` 和 `href`。当前分类为 `music.tab`、`music.group`。
- `music.songPager`、`music.listPager` 提供 `index`、`pages`、`previous`、`next`、`updated`。没有前后页时 URL 为空。

优先使用 `th:text` 输出来自网易云的文本。模板中若额外调用 Finder，该调用仍由独立的 Finder 列控制。参考 Halo 的[插件模板说明](https://docs.halo.run/developer-guide/plugin/api-reference/server/template-for-theme)和 [Finder 说明](https://docs.halo.run/developer-guide/plugin/api-reference/server/finder-for-theme)。
