"""Build the single-file Linux installer using only distribution inputs."""

import hashlib
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


ROOT = Path(__file__).resolve().parents[2]
OUTPUT = ROOT / "build/distributions/halo-netease.pyz"
BRIDGE = ROOT / "deploy/netease-api"
FILES = (
    ".dockerignore", "Dockerfile", "package.json", "package-lock.json",
    "bridge.cjs", "server.cjs", "music.cjs", "halo.compose.yaml",
)


def build():
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    sources = {"__main__.py": Path(__file__).with_name("install.py")}
    sources.update({f"deploy/netease-api/{name}": BRIDGE / name for name in FILES})
    with ZipFile(OUTPUT, "w") as archive:
        for name, source in sources.items():
            item = ZipInfo(name)
            item.create_system = 3
            item.external_attr = 0o100644 << 16
            data = source.read_bytes().replace(b"\r\n", b"\n")
            archive.writestr(item, data, compress_type=ZIP_DEFLATED)
    print(hashlib.sha256(OUTPUT.read_bytes()).hexdigest(), OUTPUT.name)


if __name__ == "__main__":
    build()
