"""Install the bundled netease-bridge next to one existing Compose Halo site."""

import argparse
import copy
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import zipfile


ROOT = Path("/opt/halo-netease")
OVERLAY = ROOT / "music.override.json"
SECRETS = ROOT / ".netease-secrets"
SOURCE = ROOT / "deploy/netease-api"
STATE = ROOT / "installation.json"
SERVICE = "netease-bridge"
NETWORK = "music-auth"
LABEL = "com.docker.compose."
FILES = {"netease_storage": "storage.key", "netease_token": "bridge.token",
         "netease_cert": "bridge.crt", "netease_tls_key": "bridge.key"}
HALO_FILES = ["netease_storage", "netease_token", "netease_cert"]


class Stop(Exception):
    """A message safe for display in a terminal or support request."""


def require(condition, message):
    if not condition:
        raise Stop(message)


def run(args, error="Docker 检查失败。请检查 Docker 和 Compose 状态。", cwd=None, timeout=90):
    # Rendered Compose configs and inspect output may contain database credentials.
    try:
        result = subprocess.run(args, cwd=cwd, capture_output=True, text=True, timeout=timeout)
    except (OSError, subprocess.TimeoutExpired, UnicodeError):
        raise Stop(error) from None
    require(result.returncode == 0, error)
    return result.stdout.strip()


def docker(*args, **options):
    return run(["docker", *args], **options)


def inspect(container):
    return json.loads(docker("inspect", "--type", "container", container))[0]


def discover():
    rows = docker("ps", "-a", "--format", '{{.ID}} {{.Image}} {{.Label "com.docker.compose.service"}}')
    sites, bridges = [], []
    for row in rows.splitlines():
        fields = row.split()
        image = fields[1].split("@")[0].rsplit("/", 1)[-1].split(":")[0]
        if image in ("halo", "halo-pro"):
            sites.append(fields[0])
        if fields[2:] == [SERVICE] or image.startswith("halo-netease-bridge"):
            bridges.append(fields[0])
    require(len(sites) == 1, "需要且只能有一个 Halo 容器（含已停止的站点）。请改用手动部署教程。")
    site = inspect(sites[0])
    require(site["State"]["Running"], "请先启动原 Halo 站点。")
    labels = site["Config"].get("Labels") or {}
    project = labels.get(LABEL + "project")
    name = labels.get(LABEL + "service")
    directory = labels.get(LABEL + "project.working_dir")
    files = labels.get(LABEL + "project.config_files", "").split(",")
    require(project and name and directory and name != SERVICE and os.path.isabs(directory),
            "无法识别原 Compose 项目。请使用手动部署教程。")
    base = [f for f in files if f != str(OVERLAY)]
    require(base and all(os.path.isabs(f) and Path(f).is_file() for f in base),
            "找不到原 Compose 配置文件，请从管理面板核对路径。")
    identity = {"project": project, "service": name, "directory": directory, "files": base}
    if ROOT.exists() or ROOT.is_symlink():
        require(not ROOT.is_symlink() and STATE.is_file() and not STATE.is_symlink()
                and ROOT.stat().st_uid == 0 and ROOT.stat().st_mode & 0o077 == 0
                and json.loads(STATE.read_text()) == identity,
                "检测到已有部署目录。请保留原文件，按手动教程检查，切勿重新生成密钥。")
        require(all((SECRETS / file).is_file() for file in FILES.values()) and OVERLAY.is_file(),
                "原安装文件不完整。请从备份恢复，不会重置密钥。")
    else:
        require(not bridges and str(OVERLAY) not in files, "已有授权服务，请检查原部署，不要重复安装。")
    if bridges:
        require(len(bridges) == 1, "检测到多个授权服务，请人工核对。")
        bridge = inspect(bridges[0])
        meta = bridge["Config"].get("Labels") or {}
        require(meta.get(LABEL + "project") == project and
                meta.get(LABEL + "service") == SERVICE and
                str(OVERLAY) in meta.get(LABEL + "project.config_files", "").split(","),
                "检测到其他授权服务，已停止以保护原绑定。")
        if str(OVERLAY) in files and bridge["State"].get("Health", {}).get("Status") == "healthy":
            print("授权服务已部署且容器健康。请到 Halo「内容 → 音乐档案」检查登录状态。")
            return None
    require(str(OVERLAY) not in files, "原站已接入授权服务，请先按教程排查容器健康状态。")
    require(any(m["Destination"].rstrip("/").endswith("/.halo2") and m["RW"]
                and m["Type"] in ("volume", "bind") for m in site["Mounts"]),
            "找不到可写的 Halo 持久化目录 .halo2，禁止自动重建。")
    require(not any(m["Destination"].startswith("/run/secrets/netease_") for m in site["Mounts"]),
            "发现现有音乐密钥挂载，已保留原配置。")
    opts = ["docker", "compose", "-p", project, "--project-directory", directory]
    env_files = labels.get(LABEL + "project.environment_file", "")
    for file in env_files.split(",") if env_files else []:
        require(os.path.isabs(file) and Path(file).is_file(), "原环境文件不可用。")
        opts.extend(["--env-file", file])
    for file in base:
        opts.extend(["-f", file])
    return identity, site, opts


def read_config(command, cwd):
    return json.loads(run(command + ["config", "--format", "json"],
                          "无法解析原编排或安装配置，请检查 Compose 版本和环境文件。", cwd))


def java_uid(container):
    error = "无法确定 Java 进程的用户，请按手动教程配置权限。"
    try:
        rows = docker("top", container, "-eo", "uid,comm").splitlines()
        users = {int(r.split()[0]) for r in rows if len(r.split()) == 2
                 and r.split()[0].isdigit() and r.split()[1] == "java"}
    except Stop:
        # BusyBox ps supports pid,comm but not uid. The daemon must be local.
        rows = docker("top", container, "-eo", "pid,comm", error=error).splitlines()
        pids = [r.split()[0] for r in rows if len(r.split()) == 2
                and r.split()[0].isdigit() and r.split()[1] == "java"]
        users = set()
        for pid in pids:
            try:
                status = (Path("/proc") / pid / "status").read_text()
            except OSError:
                raise Stop(error) from None
            fields = {k: v.split() for k, _, v in (r.partition(":") for r in status.splitlines())}
            ids = fields.get("Uid", [])
            require(fields.get("Name") == ["java"] and len(ids) == 4 and ids[3].isdigit(), error)
            users.add(int(ids[3]))  # Linux filesystem UID
    require(len(users) == 1, error)
    return users.pop()


def verify_site(command, info, site):
    cwd, name = info["directory"], info["service"]
    expected = site["Config"]["Labels"].get(LABEL + "config-hash")
    actual = run(command + ["config", "--hash", name], "无法校验原站配置。", cwd)
    require(expected and [name, expected] in [s.split() for s in actual.splitlines()],
            "原编排与运行中的站点不一致，或 Compose 版本已变化。请先在原管理工具中核实。")
    config = read_config(command, cwd)
    svc = config["services"].get(name, {})
    require(not svc.get("network_mode") and svc.get("networks") and not svc.get("build")
            and not svc.get("volumes_from") and svc.get("image")
            and SERVICE not in config["services"] and NETWORK not in config.get("networks", {})
            and not set(FILES).intersection(config.get("secrets", {})),
            "站点使用特殊网络、构建方式或同名服务，请改用手动部署。")
    require(docker("image", "inspect", "--format", "{{.Id}}", svc["image"]) == site["Image"],
            "原镜像标签已变化。请先确认 Halo 版本，避免意外升级。")
    for mount in svc.get("volumes", []):
        require(mount.get("type") != "volume" or mount.get("source"), "发现匿名卷，请手动部署。")
    data = [m for m in svc.get("volumes", []) if m.get("target", "").rstrip("/").endswith("/.halo2")]
    require(len(data) == 1 and data[0].get("source") and not data[0].get("read_only"),
            "原编排未声明唯一的 Halo 持久化目录。")
    volume = data[0]
    source = volume["source"]
    if volume["type"] == "volume":
        source = config["volumes"][source]["name"]
    require(any(m["Destination"].rstrip("/") == volume["target"].rstrip("/")
                and m["Type"] == volume["type"] and m["RW"]
                and (m.get("Name") if m["Type"] == "volume" else m["Source"]) == source
                for m in site["Mounts"]), "站点持久化目录与原配置不一致，请手动核对。")
    return config, java_uid(site["Id"])


def overlay(config, name):
    # Keep the original networks, including the implicit default network.
    networks = list(config["services"][name]["networks"]) + [NETWORK]
    return {
        "services": {
            name: {"networks": networks, "secrets": HALO_FILES},
            SERVICE: {
                "extends": {"file": str(SOURCE / "halo.compose.yaml"), "service": SERVICE},
                "build": {"context": str(SOURCE), "target": "bridge"},
                "image": "halo-netease-bridge-local:1.2.1",
            },
        },
        "networks": {NETWORK: {}},
        "secrets": {key: {"file": str(SECRETS / file)} for key, file in FILES.items()},
    }


def validate_change(before, after, name):
    error = "合并后的编排与预期不同。未重建 Halo，请改用手动教程。"
    reduced = copy.deepcopy(after)
    bridge = reduced["services"].pop(SERVICE)
    require(not bridge.get("ports") and set(bridge["networks"]) == {NETWORK}
            and bridge["build"]["target"] == "bridge" and bridge.get("healthcheck")
            and {v["source"] for v in bridge["secrets"]} == set(FILES) - {"netease_storage"}, error)
    reduced["networks"].pop(NETWORK)
    for key in FILES:
        reduced["secrets"].pop(key)
    if not reduced["secrets"] and "secrets" not in before:
        del reduced["secrets"]
    svc = reduced["services"][name]
    svc["networks"].pop(NETWORK)
    require({v["source"] for v in svc["secrets"] if v["source"] in FILES} == set(HALO_FILES), error)
    svc["secrets"] = [v for v in svc["secrets"] if v["source"] not in FILES]
    if not svc["secrets"] and "secrets" not in before["services"][name]:
        del svc["secrets"]
    require(reduced == before, error)


def prepare(info, config, uid):
    if ROOT.exists():
        require(json.loads(OVERLAY.read_text()) == overlay(config, info["service"]),
                "旧安装配置与当前站点不匹配，请手动核对。")
        return
    ROOT.mkdir(mode=0o700)
    SOURCE.mkdir(parents=True)
    SECRETS.mkdir(mode=0o700)
    with zipfile.ZipFile(sys.argv[0]) as bundle:
        for name in (".dockerignore", "Dockerfile", "package.json", "package-lock.json",
                     "bridge.cjs", "music.cjs", "server.cjs", "halo.compose.yaml"):
            (SOURCE / name).write_bytes(bundle.read("deploy/netease-api/" + name))
            (SOURCE / name).chmod(0o644)
    for name in ("storage.key", "bridge.token"):
        (SECRETS / name).write_text(os.urandom(32).hex())
    run(["openssl", "req", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1",
         "-nodes", "-x509", "-days", "825", "-subj", "/CN=netease-bridge",
         "-addext", "subjectAltName=DNS:netease-bridge", "-addext", "basicConstraints=critical,CA:FALSE",
         "-addext", "extendedKeyUsage=serverAuth", "-keyout", str(SECRETS / "bridge.key"),
         "-out", str(SECRETS / "bridge.crt")], "创建证书失败，请核对 OpenSSL 版本。")
    # The pinned node:24-alpine image runs the service as node (1000:1000).
    for name, owner, group, mode in [
        ("storage.key", uid, 0, 0o400), ("bridge.key", 1000, 0, 0o400),
        ("bridge.token", uid, 1000, 0o440), ("bridge.crt", uid, 1000, 0o440),
    ]:
        os.chown(SECRETS / name, owner, group)
        (SECRETS / name).chmod(mode)
    OVERLAY.write_text(json.dumps(overlay(config, info["service"]), indent=2))
    STATE.write_text(json.dumps(info, indent=2))


def start(info, site, command, before, uid):
    name, cwd = info["service"], info["directory"]
    merged = command + ["-f", str(OVERLAY)]
    prepare(info, before, uid)
    validate_change(before, read_config(merged, cwd), name)
    print("正在构建授权服务，首次下载依赖可能需要几分钟。", flush=True)
    run(merged + ["build", SERVICE], "构建失败。请检查 Docker 镜像仓库和 npm 连通性，再执行同一命令。", cwd, 1200)
    up = ["up", "-d", "--no-build", "--pull", "never", "--no-deps", "--wait", "--wait-timeout", "150"]
    run(merged + up + [SERVICE], "授权服务未就绪，尚未重建 Halo。请检查 Docker 网络和文件权限。", cwd, 240)
    require(verify_site(command, info, site) == (before, uid) and inspect(site["Name"])["Id"] == site["Id"],
            "安装期间原站发生变化，已停止，请检查原站配置。")
    print("授权服务已通过自检，正在接入原 Halo。", flush=True)
    try:
        run(merged + up + [name], "重建 Halo 失败。", cwd, 360)
        container = run(merged + ["ps", "-q", name], "未找到原 Halo 服务。", cwd)
        current = inspect(container)
        mounted = {m["Destination"] for m in current["Mounts"] if not m["RW"]}
        require(current["State"]["Running"] and current["Image"] == site["Image"]
                and all("/run/secrets/" + key in mounted for key in HALO_FILES),
                "Halo 状态或密钥挂载异常。")
    except (Stop, KeyboardInterrupt, KeyError, ValueError, TypeError, IndexError):
        print("接入未完成，正在用原编排恢复 Halo。安装目录和密钥会保留。", flush=True)
        run(command + up + [name], "无法自动恢复，请在原管理面板用原编排恢复 Halo。请勿删除数据卷或密钥。", cwd, 360)
        raise Stop("已按原编排启动 Halo，请确认站点状态后查看手动教程。") from None
    print("部署已完成。请等 Halo 启动后打开「内容 → 音乐档案」，扫码绑定并点击「立即同步」。")
    print("请安全备份 /opt/halo-netease 和原站数据。面板重建原站后如挂载丢失，可再次运行本文件。")


def main():
    parser = argparse.ArgumentParser(description="为已有 Halo 部署网易云音乐私有授权服务")
    parser.add_argument("--check", action="store_true", help="只检查运行环境和站点，不写入文件")
    options = parser.parse_args()
    require(sys.platform.startswith("linux") and sys.version_info >= (3, 8), "请使用 Linux 和 Python 3.8 或更高版本。")
    require(os.geteuid() == 0, "请使用服务器管理员账号运行，或在命令前加 sudo。")
    require(zipfile.is_zipfile(sys.argv[0]), "请使用完整的 halo-netease.pyz 安装文件。")
    require(shutil.which("docker") and shutil.which("openssl"), "需要 Docker 和 OpenSSL。")
    require(not os.environ.get("DOCKER_HOST") and
            docker("context", "inspect", "--format", "{{.Endpoints.docker.Host}}") == "unix:///var/run/docker.sock",
            "只支持本机默认 Docker 引擎。")
    security = docker("info", "--format", "{{json .SecurityOptions}}")
    require(not any(s in security for s in ("rootless", "userns", "selinux")),
            "当前隔离方式需要单独处理文件权限，请改用手动部署。")
    version = docker("compose", "version", "--short", error="需要 Docker Compose v2。").lstrip("v").split(".")
    require(len(version) >= 2 and (int(version[0]), int(version[1])) >= (2, 24),
            "自动安装需要 Docker Compose 2.24 或更高版本。")
    os.umask(0o077)
    found = discover()
    if found is None:
        return
    info, site, command = found
    config, uid = verify_site(command, info, site)
    print("已识别 Halo 项目 {}，服务 {}。".format(info["project"], info["service"]))
    if options.check:
        print("预检查通过，未更改站点。")
        return
    print("将安装到 /opt/halo-netease 并重建这个 Halo 容器，网站会短暂中断。")
    print("请先备份数据库、Halo 工作目录和原编排，确认站点正确且配置来源可信。")
    if input("已备份并确认继续？输入 yes，其他输入退出：").strip().lower() != "yes":
        print("已取消。")
        return
    start(info, site, command, config, uid)


if __name__ == "__main__":
    try:
        main()
    except Stop as exc:
        sys.exit("提示：" + str(exc))
    except (OSError, EOFError, KeyboardInterrupt, ValueError, KeyError, IndexError, TypeError, zipfile.BadZipFile):
        sys.exit("安装未完成，请检查安装文件、运行环境和原站状态。保留原数据与密钥，参阅手动部署教程。")
