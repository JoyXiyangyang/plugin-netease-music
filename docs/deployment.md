# 给 Halo 部署网易云音乐档案

**装好插件，在服务器上运行一条命令，回 Halo 扫码。** 安装器会部署插件需要的私有授权服务 `netease-bridge`。已有正常运行的服务可直接[绑定账号](#绑定账号与公开页面)。

## 快速安装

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

两种方式使用同一个安装器。核对终端显示的站点，确认备份后输入 `yes`。看到「部署已完成」即可回到 Halo。若提示无法识别站点，请停下并查看[手动部署说明](#手动部署与开发者说明)，不要删除原有目录或密钥。

> 服务器需有 Python 3.8+、OpenSSL 和 Docker Compose 2.24+。方式二省去了服务器访问 GitHub 的步骤。首次构建仍需访问 Docker 镜像仓库和 npm，同步时需要能连接网易云。

### 3. 回到 Halo 扫码

打开「内容 → 音乐档案」，点击 **扫码绑定**。用网易云音乐 App 确认后，点 **立即同步**。看到本地快照更新，安装就完成了。

首次绑定默认仅自己可见。想分享周榜，可在「设置公开范围」里只勾「一周排行」的「档案页」一列，保存并确认。再用无痕窗口访问本站 `/music`。更多选项见[绑定与公开页面](#绑定账号与公开页面)。

---

## 手动部署与开发者说明

快速安装已成功的用户可跳过下面的手动部署步骤。日常管理请看[安装器维护](#安装器维护)。以下内容适合需要自行管理网络、密钥或测试环境的用户。

本教程以插件 **1.2.1**、单实例 Halo **2.27.0 及以上**为例。已有站点会短暂重建 Halo 容器，请安排维护时间。只需选择一条路线。

| 你的情况 | 从这里开始 | 完成后应看到 |
| --- | --- | --- |
| 以前已经扫码成功，想确认服务是否还在 | [先查现状](#先查现状) | 容器健康，后台在线检查成功 |
| 服务器上已有 Halo，选择手动部署 | [准备部署包](#准备部署包) → [已有站点](#已有站点) | 原来的站点、数据库和域名不变，新增一个私有容器 |
| 想先在自己的电脑上试用 | [准备部署包](#准备部署包) → [本地试用](#本地试用) | 本机可访问一套独立的 Halo 2.28.0 |
| 已经能扫码，想展示音乐档案 | [绑定账号与公开页面](#绑定账号与公开页面) | 后台同步成功，访客只能看到你授权的栏目 |

如果只有 Halo 后台权限，先请服务器管理员完成授权服务、容器网络和文件挂载。插件没有可填写的公共 API 地址。宿主机直接运行 Java、使用 `network_mode: host` 或多副本部署的站点，不能直接套用下面的容器网络配置。

## 先查现状

访客打开 `/music` 时读取的是 Halo 已保存的资料，页面能打开不能证明授权服务当前可用。在**运行 Halo 的那台服务器**上执行以下命令。1Panel 用户也可以在容器列表里搜索 `netease-bridge`。

```bash
docker ps -a --filter "label=com.docker.compose.service=netease-bridge" --format "table {{.Names}}\t{{.Status}}"
```

- 出现 `Up ... (healthy)` 表示服务通过了容器内的 HTTPS 自检。已绑定时，请在「内容 → 音乐档案」点 **检查登录状态**。成功后无需重复部署。未绑定时可用生成二维码验证联通性。
- 出现 `Exited`、`Restarting` 或 `unhealthy`，先看[故障排查](#故障排查)。有旧绑定时保留原密钥，避免初始化出另一套配置。
- 没有输出时，用 `docker ps -a` 检查是否用了自定义服务名或其他部署方式。若提示无法连接 Docker，先确认当前主机和 Docker 引擎状态。多站点要核对容器所属的项目和网络。

## 安装器维护

- 两种快速安装方式运行同一个 Python 单文件程序。程序包含授权服务的构建文件和锁文件，服务器无需安装 Node.js、Java 构建工具或 Git。可用 `python3 -I halo-netease.pyz --check` 只做预检查。该检查不启动容器，不验证外网连通性。下载或传输后，可使用 `sha256sum halo-netease.pyz` 对照下面的校验值。

  ```text
  defe908971706cbfbffef66d3bfcc9dbcce17807587f56406b05f74dea67b67b  halo-netease.pyz
  ```

- 仅支持可信的本机 Linux Docker Compose 项目，单个运行中的 `halo` 或 `halo-pro` 镜像，显式持久化 `.halo2`。需要可用的原编排文件、匹配的镜像与配置、支持 `-addext` 的 OpenSSL。在线命令还使用 `curl`、`mktemp`、`sha256sum`。多个站点、其他私有服务、主机网络、远程 Docker、rootless、用户命名空间或 SELinux 环境请使用手动步骤。
- 自动安装保留原编排文件。程序生成 `/opt/halo-netease/music.override.json`，在原项目上追加网络和密钥。它先构建并自检授权服务，再单独重建 Halo 容器。若重建命令失败或挂载检查异常，程序会尝试用原编排启动 Halo。未配置健康检查的站点，容器运行后 Halo 可能仍在初始化，请等原页面和管理后台可用后再检查登录。
- 请安全备份原站数据库、工作目录、原编排和 `/opt/halo-netease/`，密钥单独保管。使用 1Panel 升级或重建时，面板可能只读取原编排。若附加配置丢失且原项目位置和服务名未变，可重新运行同一安装器。若识别失败，请核对原项目和挂载，不要删目录重试。
- 自己维护编排时，沿用原项目名、环境文件和原 `-f` 文件顺序，最后追加 `-f /opt/halo-netease/music.override.json`。自动安装与下文手动独立项目的网络名、项目结构不同，请勿叠加。仅升级插件时，先核对目标版本的授权服务要求。再次运行同版安装器不会自动升级已有服务。
- 开发者在仓库根目录运行 `python3 deploy/installer/build.py`，产物是 `build/distributions/halo-netease.pyz`。脚本仅打包[安装逻辑](../deploy/installer/install.py)和授权服务所需的八个文件。发布前执行 `python3 -B deploy/installer/test_install.py`，在隔离站点验证启动和失败恢复，核对两处在线命令与上方 SHA-256，再将对应构建产物作为发行附件提供，下载后再核对一次校验值。

### 快速安装后怎样恢复

| 后台或终端现象 | 恢复方法 |
| --- | --- |
| 「检查登录状态」提示暂时无法连接，授权服务为 `Exited` | 在容器列表中确认站点和容器名，启动原 `netease-bridge` 容器，等状态变为 `healthy` 后再点「检查登录状态」。保留绑定，无需先解绑 |
| 面板重建 Halo 后显示「凭据无法读取」 | 先确认原密钥文件完整，再查看 Halo 容器内的 `/run/secrets/` 是否仍有 `netease_storage`、`netease_token` 和 `netease_cert` 三项只读挂载。如果面板只应用了原编排，且原项目路径和服务名未变，在同一台主机重新运行安装器即可补回挂载。如果密钥丢失，先从备份恢复原文件 |
| 安装器提示已按原编排启动 Halo | 先检查站点文章、后台和数据卷是否正常。核对失败的健康检查、网络与挂载，修复后用原安装文件重试。保留 `/opt/halo-netease/`，重试会复用已有密钥 |

恢复后请以后台「检查登录状态」的在线结果为准。已经绑定的站点无需再次扫码，除非网易云确认登录已失效。

## 准备部署包

1. 在服务器上检查工具。下文使用支持 `--wait` 的 Docker Compose v2、Node.js 24、支持 `-addext` 的 OpenSSL。首次构建要能访问 Docker 镜像仓库和 npm，运行时授权服务需要能访问网易云。正式站请通过 HTTPS 登录 Halo 控制台。

   ```bash
   docker version
   docker compose version
   node --version
   openssl version
   ```

2. 下载 [v1.2.1 完整部署包](https://github.com/JoyXiyangyang/plugin-netease-music/releases/download/v1.2.1/plugin-netease-music-1.2.1.zip)和 [SHA256SUMS](https://github.com/JoyXiyangyang/plugin-netease-music/releases/download/v1.2.1/SHA256SUMS)。已经从市场安装同版本插件的用户也需要 ZIP 里的部署文件。无需另行编译。
3. 核对 ZIP 的 SHA-256，再解压到独立的非公开目录。以下 Linux 示例假设当前目录中有这两个下载文件，目标目录尚未使用。每一步都要成功再继续。**已有安装请走[升级与恢复](#升级与恢复)，不要覆盖原目录。**

   ```bash
   sha256sum plugin-netease-music-1.2.1.zip
   cat SHA256SUMS
   ```

   将第一行的摘要与清单中 **.zip** 那一行比对。完全一致后再执行以下命令，核对解压出的 JAR 与清单中的 **.jar** 一行。

   ```bash
   unzip plugin-netease-music-1.2.1.zip -d /opt/halo-netease
   cd /opt/halo-netease
   sha256sum plugin-netease-music-1.2.1.jar
   ```

   Windows 可用 `Get-FileHash -Algorithm SHA256 .\plugin-netease-music-1.2.1.zip` 核对，解压后对 JAR 再核对一次。macOS 可用 `shasum -a 256`。后文把能同时看到 `deploy/`、`docs/` 和 JAR 的目录称为**解压目录**。

4. 首次安装时在解压目录生成密钥。Linux 或 macOS 运行 `node deploy/netease-api/init-secrets.cjs`。Windows 用运行 Docker Desktop 的账号在 PowerShell 执行 `.\deploy\netease-api\init-secrets.ps1`。

脚本创建隐藏目录 `.netease-secrets/`。只核对文件名，不要把文件内容贴到日志、工单或聊天中。单独安全备份这四个文件。

| 宿主机文件 | Halo 容器内路径 | 授权容器内路径 |
| --- | --- | --- |
| `storage.key` | `/run/secrets/netease_storage` | 无 |
| `bridge.token` | `/run/secrets/netease_token` | `/run/secrets/netease_token` |
| `bridge.crt` | `/run/secrets/netease_cert` | `/run/secrets/netease_cert` |
| `bridge.key` | 无 | `/run/secrets/netease_tls_key` |

### Linux 文件权限

普通 Linux Docker 的文件挂载会受宿主机权限影响。脚本默认仅允许文件所有者读写。授权镜像中的 `node` 用户使用 UID 1000。如果用 root 初始化文件，可用 ACL 只额外授予该用户读取所需三个文件的权限。下面的命令需要 `setfacl`，常见发行版由 `acl` 包提供。

```bash
setfacl -m u:1000:r .netease-secrets/bridge.token .netease-secrets/bridge.crt .netease-secrets/bridge.key
```

已有站点用 `docker top 你的Halo容器名 -eo uid,comm` 查看 Java 进程的宿主机 UID。若该进程不能读文件，按实际 UID 授权。下例的 `1001` 仅为示例。使用 rootless Docker 或用户命名空间时，两端均按映射后的宿主机 UID 核对。

```bash
setfacl -m u:1001:r .netease-secrets/storage.key .netease-secrets/bridge.token .netease-secrets/bridge.crt
```

不要把整个目录改成全员可读，也不要把整个密钥目录挂给两个容器。Windows 使用上述 PowerShell 脚本管理权限，跳过 Linux ACL 命令。

## 已有站点

以下以同一台 Linux 主机上的 1Panel 或 Docker Compose 为例。授权服务单独管理，Halo 只增加一张专用网络和三个只读文件挂载。已有站点**跳过本地试用**，不要启动 `standalone.compose.yaml`。

### 第一步　记录原站配置

备份数据库、Halo 工作目录、原 Compose 文件及对应的环境配置。在 1Panel 中找到安装的 Halo 实例和它的编排配置。也可以用以下命令核对容器名、项目名、服务名和原配置文件路径。

```bash
docker ps --format "table {{.Names}}\t{{.Image}}\t{{.Status}}"
docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' 你的Halo容器名
docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' 你的Halo容器名
docker inspect -f '{{index .Config.Labels "com.docker.compose.project.config_files"}}' 你的Halo容器名
```

将命令中的 `你的Halo容器名` 换成第一行命令查到的实际名称。后面修改的是 **Compose 服务名**，它可能与容器名不同。没有这些标签时，先从实际管理工具核对部署方式。

### 第二步　单独启动授权服务

在解压目录操作。首次创建一张只给这两个容器使用的网络。若已有同名网络，先核对成员和用途，多站点请为每个站点使用不同的网络名、项目名、目录和密钥。

```bash
cd /opt/halo-netease
docker network create halo-netease-auth
```

在这里新建 `bridge.compose.yaml`，与 `deploy/` 同级。下面的配置通过 [Compose extends](https://docs.docker.com/compose/how-tos/multiple-compose-files/extends/) 复用包内[授权服务的健康检查和运行限制](../deploy/netease-api/halo.compose.yaml)，只启动一个服务。

```yaml
services:
  netease-bridge:
    extends:
      file: ./deploy/netease-api/halo.compose.yaml
      service: netease-bridge
    build:
      context: ./deploy/netease-api
      target: bridge
    image: halo-netease-bridge:1.2.1

networks:
  music-auth:
    external: true
    name: halo-netease-auth

secrets:
  netease_cert:
    file: ./.netease-secrets/bridge.crt
  netease_tls_key:
    file: ./.netease-secrets/bridge.key
  netease_token:
    file: ./.netease-secrets/bridge.token
```

执行第一条命令应只输出 `netease-bridge`。镜像在本机从包内源码构建。构建完成再启动，最后确认状态包含 `healthy`。

```bash
docker compose -p halo-music-auth -f bridge.compose.yaml config --services
docker compose -p halo-music-auth -f bridge.compose.yaml build netease-bridge
docker compose -p halo-music-auth -f bridge.compose.yaml up -d --wait netease-bridge
docker compose -p halo-music-auth -f bridge.compose.yaml ps
```

插件固定访问 `https://netease-bridge:13002`，证书对应这个名称。保留服务名，不用配置域名、反向代理或端口转发。不要对外开放 13002，也无需启动 13000 的匿名接口或 13001 的临时扫码工具。

### 第三步　把原 Halo 接入专用网络

打开**原站**的 Compose 配置。以下片段假设服务名为 `halo`，原先使用隐式的 `default` 网络。把新增项合并到已有的同名字段，**不要用整个示例替换原配置**。将宿主机路径改成你的绝对路径，容器内的路径保持不变。

```yaml
services:
  halo:
    # 保留原镜像、端口、环境变量、启动参数和数据卷
    networks:
      - default
      - music-auth
    volumes:
      # 保留原有挂载，在列表末尾追加这三行
      - /opt/halo-netease/.netease-secrets/storage.key:/run/secrets/netease_storage:ro
      - /opt/halo-netease/.netease-secrets/bridge.token:/run/secrets/netease_token:ro
      - /opt/halo-netease/.netease-secrets/bridge.crt:/run/secrets/netease_cert:ro

networks:
  # 保留顶层已有网络，再加入这一项
  music-auth:
    external: true
    name: halo-netease-auth
```

- 原站如果已列出数据库、代理或 1Panel 网络，就保留它们，仅追加 `music-auth`。原来是映射写法时，追加 `music-auth: {}`，不要混用列表和映射。原本没有显式网络时保留示例里的 `default`，以免断开原数据库。
- 顶层和服务内的 `networks` 缩进不同。不要重复声明同一级的 `services`、`networks` 或 `volumes`。两个项目都使用[同一张外部网络](https://docs.docker.com/compose/how-tos/networking/#use-an-existing-external-network)，只有 Halo 和授权服务需要加入。
- 先确认三个宿主机文件确实存在。保存前检查数据库地址、站点外部地址、数据卷、网络和原项目名均未改变。

**使用 1Panel** 时，在原应用编排里保存修改，使用原应用的更新或重建操作让配置生效。不要新建另一套 Halo。确认站点仍显示原来的文章和管理员。面板升级后再检查这三项挂载和专用网络是否保留。

**直接使用 Compose** 时，回到原 Halo 项目目录，沿用原来的项目名、`-f` 文件顺序和环境文件。下例仅适用于项目名为 `blog`、文件为 `compose.yaml`、服务名为 `halo` 的情况。校验通过后只更新 Halo 服务。与面板操作二选一。

```bash
docker compose -p blog -f compose.yaml config --quiet
docker compose -p blog -f compose.yaml config --services
docker compose -p blog -f compose.yaml up -d --no-deps halo
```

### 第四步　验证网络与挂载

```bash
docker network inspect halo-netease-auth --format '{{range .Containers}}{{println .Name}}{{end}}'
docker inspect -f '{{range .Mounts}}{{println .Destination .RW}}{{end}}' 你的Halo容器名
```

第一条应列出原 Halo 和授权容器。第二条中 `/run/secrets/netease_storage`、`netease_token`、`netease_cert` 三项均应显示 `false`，即只读。以上命令不会输出文件内容。接着去[绑定账号与公开页面](#绑定账号与公开页面)。

## 本地试用

完成[准备部署包](#准备部署包)后，在**独立的解压目录**执行以下命令。此路线直接使用包内两份配置，无需创建外部网络或编写上面的 YAML。Linux 用户先核对[文件权限](#linux-文件权限)。

```bash
docker compose -p halo-music --project-directory . -f deploy/netease-api/standalone.compose.yaml -f deploy/netease-api/halo.compose.yaml config --services
docker compose -p halo-music --project-directory . -f deploy/netease-api/standalone.compose.yaml -f deploy/netease-api/halo.compose.yaml up -d --build --wait halo228 netease-bridge
docker compose -p halo-music --project-directory . -f deploy/netease-api/standalone.compose.yaml -f deploy/netease-api/halo.compose.yaml ps
```

第一条应列出 `halo228` 和 `netease-bridge`。启动后等待 Halo 完成初始化，再打开 [本机安装向导](http://127.0.0.1:18090/)，创建管理员并登录。这个地址只在运行 Docker 的电脑上可用。若 18090 被占用，首次启动前在同一终端执行 `export HALO_MUSIC_PORT=18091`，PowerShell 用 `$env:HALO_MUSIC_PORT = '18091'`，之后用新端口打开。

试用完毕后可执行以下命令停止这两个容器并保留数据。再次使用时在原目录沿用同一项目名、端口、密钥和启动命令。不要将试用站的密钥和生产数据混用。

```bash
docker compose -p halo-music --project-directory . -f deploy/netease-api/standalone.compose.yaml -f deploy/netease-api/halo.compose.yaml stop
```

## 绑定账号与公开页面

1. **安装并启用插件。** 已从 Halo 应用市场装好同版插件的用户可直接进入下一步。手动安装时，打开「系统 → 插件 → 安装 → 本地上传」，只选择 `plugin-netease-music-1.2.1.jar`。启用后刷新控制台。
2. **扫码。** 进入「内容 → 音乐档案」（`/console/netease-music`），点击「扫码绑定」。用本人的网易云音乐 App 扫码，核对手机上的登录提示再确认。一个站点绑定一个账号。已绑定的站点直接点「检查登录状态」，无需先解绑。
3. **确认能取到新数据。** 点击「立即同步」，查看本地快照中各项更新时间和状态。选择同步周期并保存才会自动更新。默认仅手动。「刷新快照」只读本站，无法检查网络是否畅通。
4. **选择是否公开。** 首次安装默认全部私密，只想自己查看可以在这里结束。想显示周榜时，先确认「一周排行」已同步成功，进入「设置公开范围」，只勾「一周排行」行的「档案页」列，点「保存公开范围」，核对新增项并「确认公开」。
5. **以访客身份验收。** 在无痕窗口打开自己站点的 `/music`。确认看到周榜后，可在 Halo 菜单里添加该链接。REST API 和 Finder 各自独立授权，单独开放档案页时，未开放的周榜 API 仍返回 404。若仅为验证，取消勾选并保存，再次用无痕窗口确认关闭。

| 验证点 | 成功说明 |
| --- | --- |
| 授权容器显示 `healthy` | 容器内 HTTPS 健康检查通过 |
| 能生成二维码，或已绑定账号在线检查成功 | Halo 能使用挂载的证书和令牌请求授权服务，并完成对应的上游请求 |
| 「立即同步」后相应栏目的成功时间更新 | 该类数据已从上游取回并写入本站 |
| 无痕窗口只显示已授权的内容 | 至少这次访客请求使用了预期的公开范围 |

完整的字段和年报选项见[公开范围与主题接入](./public-music.md#管理员配置)。如果网易云仅拒绝最近播放或月报，原有历史仍可能按原授权展示。需要停止展示时，主动撤回对应入口的授权，同时检查使用这些数据的统计栏目。

## 故障排查

| 现象 | 从哪里查 |
| --- | --- |
| 只装了市场插件，点扫码没有二维码 | 先查 `netease-bridge`。匿名服务能访问、13000 能返回数据，都无法代替私有授权服务 |
| `no such service`、找不到 Dockerfile 或密钥 | 核对解压目录、文件名和 `-f` 选项。本地试用必须带 `--project-directory .`，已有站点的 `bridge.compose.yaml` 必须与 `deploy/` 同级 |
| `network ... declared as external, but could not be found` | 核对两个项目是否使用同一台 Docker 主机、同一张已创建的专用网络。不要把容器接到任意共享网络 |
| 容器反复重启或一直不健康 | 查看下方健康检查结果。核对授权服务的三个文件、Linux 文件权限、证书和私钥是否配对。服务默认关闭容器日志，日志为空属正常 |
| 容器健康，Halo 仍提示服务未就绪 | 复查 Halo 的网络、服务名、三个只读文件和进程权限。两端必须使用同一份令牌和证书。检查主机时间、证书有效期和服务访问网易云的网络，二维码过期后重新生成 |
| 原站突然出现安装向导或连不上数据库 | 暂停操作，不要重新初始化。检查原项目名、环境文件、数据卷、数据库网络和服务名，恢复原编排后先确认原站正常 |
| 后台可见但 `/music` 为 404 | 检查是否有已同步且已确认公开的主数据。只勾封面、播放时间或次数不会生成页面。若已开放，再检查主题覆盖、反向代理和 CDN 缓存 |
| 升级后无法解密或提示凭据不可用 | 先核对并恢复与当前数据库、历史目录匹配的原 `storage.key`。重新生成的密钥不能解开旧数据，先不要解绑或清理文件 |

以下检查只显示健康状态和证书信息。用容器列表中的实际名称替换 `授权容器名`。证书命令在解压目录执行。

```bash
docker inspect -f '{{.State.Health.Status}}' 授权容器名
openssl x509 -in .netease-secrets/bridge.crt -noout -subject -dates
```

反馈问题时提供 Halo 和插件版本、部署方式、容器状态、失败操作和脱敏后的错误信息。不要发送完整的 Compose 渲染结果、`docker inspect` 输出、Cookie、二维码、服务令牌或私钥。

## 升级与恢复

1. **保留恢复点。** 备份数据库、Halo 工作目录（含 `plugin-data/plugin-netease-music/history-v1/`）、原部署配置、旧 JAR 和对应版本的授权服务。另行保管原 `.netease-secrets/`。暂停同步，记录三个入口的公开范围。
2. **先升级授权服务。** 在新目录校验并解压目标版本。保留原项目名、专用网络和密钥路径。使用本文手动独立部署方式时，将原 `bridge.compose.yaml` 适配到新包，更新本地镜像标签，把三个 `file` 路径指向原 `.netease-secrets/` 下对应文件的绝对路径。在新目录沿用原项目名执行上文的构建和启动命令，确认健康。自动安装的站点请看[安装器维护](#安装器维护)。其他部署方式沿用各自的编排，不要叠加第二个授权服务。
3. **再更新插件。** 在原站升级插件，核对账号、已有历史、同步周期和公开范围，执行一次登录检查与同步。若主题覆盖 `templates/music.html`，同时核对[主题升级与回退说明](./release.md)。验证后恢复需要的同步周期。
4. **维护证书。** 初始化脚本签发的内部证书有效期为 825 天。到期前备份并移出原 `bridge.crt` 和 `bridge.key` 这一对文件，保留 `storage.key` 与 `bridge.token`。重新运行初始化脚本，复核文件权限，重建授权服务和 Halo 容器使两端加载新证书，再验证登录。单独重启一端可能仍使用旧证书。
5. **需要回退时**，按[维护与回退](./release.md#维护与回退)恢复相互匹配的版本和数据。恢复备份也可能恢复旧授权，重新开放前请逐列复查。
