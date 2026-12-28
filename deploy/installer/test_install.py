"""Offline tests. The Compose cases parse configuration without starting containers."""

import copy
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import build
import install as app


class InstallerTests(unittest.TestCase):
    def setUp(self):
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        root = Path(scratch.name) / "deployment"
        self.base = Path(scratch.name) / "compose.yaml"
        self.base.write_text("services:\n  halo:\n    image: halohub/halo:2.28.0\n")
        paths = patch.multiple(app, ROOT=root, SOURCE=root / "deploy/netease-api",
                               SECRETS=root / ".netease-secrets", OVERLAY=root / "music.override.json",
                               STATE=root / "installation.json")
        paths.start()
        self.addCleanup(paths.stop)
        self.original = {"services": {"halo": {"image": "halohub/halo:2.28.0", "networks": {"default": None},
                         "volumes": [{"source": "data", "target": "/root/.halo2", "type": "volume"}]}},
                         "networks": {"default": {}}, "volumes": {"data": {"name": "blog_data"}}}
        self.info = {"project": "blog", "service": "halo", "directory": str(self.base.parent),
                     "files": [str(self.base)]}
        self.site = {"Id": "one", "Image": "sha256:abc", "Name": "/blog-halo-1", "State": {"Running": True},
                     "Mounts": [{"Destination": "/root/.halo2", "RW": True, "Type": "volume", "Name": "blog_data"}],
                     "Config": {"Labels": {app.LABEL + key: value for key, value in {
                         "project": "blog", "service": "halo", "project.working_dir": str(self.base.parent),
                         "project.config_files": str(self.base), "config-hash": "original"}.items()}}}
        self.rows = "one halohub/halo:2.28.0 halo"

    def test_java_uid(self):
        with patch.object(app, "docker", return_value="UID COMMAND\n0 sh\n1234 java"):
            self.assertEqual(app.java_uid("one"), 1234)

    def test_busybox_java_uid(self):
        with patch.object(app, "docker", side_effect=[app.Stop(), "PID COMMAND\n720 java"]), \
                patch.object(Path, "read_text", return_value="Name:\tjava\nUid:\t0\t0\t0\t8123\n"):
            self.assertEqual(app.java_uid("one"), 8123)

    def test_busybox_unknown_identity(self):
        with patch.object(app, "docker", side_effect=[app.Stop(), "PID COMMAND\n720 java"]), \
                patch.object(Path, "read_text", return_value="Name:\tsh\nUid:\t0\t0\t0\t0\n"):
            self.assertRaises(app.Stop, app.java_uid, "one")

    def test_multi_site(self):
        with patch.object(app, "docker", return_value=self.rows + "\ntwo halohub/halo-pro:2.28.0 halo"):
            self.assertRaises(app.Stop, app.discover)
        self.assertFalse(app.ROOT.exists())

    def test_no_persistent_data(self):
        self.site["Mounts"] = []
        with patch.object(app, "docker", return_value=self.rows), patch.object(app, "inspect", return_value=self.site):
            self.assertRaises(app.Stop, app.discover)

    def test_existing_unmanaged_installation(self):
        app.ROOT.mkdir()
        with patch.object(app, "docker", return_value=self.rows), patch.object(app, "inspect", return_value=self.site):
            self.assertRaises(app.Stop, app.discover)
        self.assertFalse(app.STATE.exists())

    def test_other_bridge(self):
        with patch.object(app, "docker", return_value=self.rows + "\ntwo custom:1 netease-bridge"), \
                patch.object(app, "inspect", return_value=self.site):
            self.assertRaises(app.Stop, app.discover)

    def test_changed_site_config(self):
        with patch.object(app, "run", return_value="halo other"):
            self.assertRaises(app.Stop, app.verify_site, [], self.info, self.site)

    def test_wrong_data_volume(self):
        self.site["Mounts"][0]["Name"] = "old"
        with patch.object(app, "run", return_value="halo original"), \
                patch.object(app, "read_config", return_value=self.original), \
                patch.object(app, "docker", return_value=self.site["Image"]):
            self.assertRaises(app.Stop, app.verify_site, [], self.info, self.site)

    def test_managed_reinstall_is_read_only(self):
        app.ROOT.mkdir(mode=0o700)
        app.STATE.write_text(json.dumps(self.info))
        app.SECRETS.mkdir()
        for file in app.FILES.values():
            (app.SECRETS / file).write_text("keep")
        app.OVERLAY.write_text("{}")
        self.site["Config"]["Labels"][app.LABEL + "project.config_files"] += "," + str(app.OVERLAY)
        bridge = copy.deepcopy(self.site)
        bridge["State"]["Health"] = {"Status": "healthy"}
        bridge["Config"]["Labels"][app.LABEL + "service"] = app.SERVICE
        old_stat = Path.stat

        def stat(path, **kwargs):
            if path == app.ROOT:
                class Directory:
                    st_uid, st_mode = 0, 0o40700
                return Directory()
            return old_stat(path, **kwargs)

        with patch.object(Path, "stat", stat), patch.object(app, "docker", return_value=self.rows + "\ntwo local netease-bridge"), \
                patch.object(app, "inspect", side_effect=[self.site, bridge]):
            self.assertIsNone(app.discover())
        self.assertEqual((app.SECRETS / "storage.key").read_text(), "keep")

    def simulate(self, fail):
        calls = []
        current = copy.deepcopy(self.site)
        current["Mounts"] += [{"Destination": "/run/secrets/" + key, "RW": False} for key in app.HALO_FILES]

        def run(args, *unused):
            if "up" in args:
                calls.append((str(app.OVERLAY) in args, args[-1]))
                if calls[-1] == (True, fail):
                    raise app.Stop("failure")
            return "one"

        with patch.object(app, "prepare"), patch.object(app, "read_config"), patch.object(app, "validate_change"), \
                patch.object(app, "verify_site", return_value=(self.original, 0)), \
                patch.object(app, "inspect", return_value=current), patch.object(app, "run", side_effect=run):
            try:
                app.start(self.info, self.site, ["docker", "compose"], self.original, 0)
            except app.Stop:
                if not fail:
                    raise
            else:
                self.assertIsNone(fail)
        return calls

    def test_success(self):
        self.assertEqual(self.simulate(None), [(True, app.SERVICE), (True, "halo")])

    def test_bridge_failure_does_not_touch_halo(self):
        self.assertEqual(self.simulate(app.SERVICE), [(True, app.SERVICE)])

    def test_halo_failure_restores_original(self):
        self.assertEqual(self.simulate("halo"), [(True, app.SERVICE), (True, "halo"), (False, "halo")])

    @unittest.skipUnless(shutil.which("openssl"), "OpenSSL required")
    def test_build_and_prepare_once(self):
        output = self.base.parent / "test.pyz"
        with patch.object(build, "OUTPUT", output):
            build.build()
        with zipfile.ZipFile(output) as archive:
            self.assertEqual(len(archive.namelist()), 9)
            self.assertFalse(any("secret" in n for n in archive.namelist()))
        with patch.object(sys, "argv", [str(output)]), patch.object(app.os, "chown", create=True):
            app.prepare(self.info, self.original, 0)
            files = {f: f.read_bytes() for f in app.SECRETS.iterdir()}
            self.assertEqual(len(files), 4)
            self.assertEqual(len(files[app.SECRETS / "storage.key"]), 64)
            app.prepare(self.info, self.original, 0)
            self.assertEqual(files, {f: f.read_bytes() for f in app.SECRETS.iterdir()})

    @unittest.skipUnless(shutil.which("docker"), "Docker Compose CLI required")
    def test_compose_preserves_networks_and_volumes(self):
        for custom in [False, True]:
            with self.subTest(custom=custom):
                spec = copy.deepcopy(self.original)
                if custom:
                    spec["networks"] = {"panel": {"external": True, "name": "panel-network"}}
                    spec["services"]["halo"]["networks"] = {"panel": {"aliases": ["mysite"]}}
                self.base.write_text(json.dumps(spec))
                command = ["docker", "compose", "-p", "blog", "-f", str(self.base)]
                before = app.read_config(command, self.base.parent)
                with patch.object(app, "SOURCE", build.BRIDGE):
                    override = app.overlay(before, "halo")
                after = json.loads(subprocess.check_output(command + ["-f", "-", "config", "--format", "json"],
                                   input=json.dumps(override), text=True))
                app.validate_change(before, after, "halo")
                after["services"]["halo"]["volumes"] = []
                self.assertRaises(app.Stop, app.validate_change, before, after, "halo")


if __name__ == "__main__":
    unittest.main()
