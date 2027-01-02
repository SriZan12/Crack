"""Offline file and Apple build-setting checks. No Docker daemon or signing keys needed."""

import os
import plistlib
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from urllib.parse import urlsplit

import check
from init_runtime import initialize

IOS = Path(__file__).resolve().parents[1] / "crack-mobile" / "iosApp"


class RuntimeTests(unittest.TestCase):
    def test_credentials_are_private_and_do_not_overwrite(self):
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / "prod"
            initialize(target)
            with self.assertRaises(FileExistsError):
                initialize(target)
            check.private(target, directory=True)

            def read(name):
                path = target / f"{name}.env"
                check.private(path)
                return dict(line.split("=", 1) for line in path.read_text().splitlines())

            app, migration = read("api"), read("migrate")
            owner, roles, redis = read("db"), read("roles"), read("redis")
            self.assertEqual(set(app), {"DJANGO_SECRET_KEY", "DATABASE_URL", "REDIS_URL"})
            self.assertEqual(set(migration), set(app))
            self.assertTrue(app["DJANGO_SECRET_KEY"].startswith("prod-"))
            self.assertTrue(owner["POSTGRES_PASSWORD"] == roles["PGPASSWORD"])
            for config, role in [(app, "crack_app"), (migration, "crack_migrator")]:
                db = urlsplit(config["DATABASE_URL"])
                self.assertEqual(
                    (db.hostname, db.username, db.path), ("prod-db", role, "/crack_prod")
                )
                self.assertTrue(db.password == roles[f"{role.upper()}_PASSWORD"])
                self.assertTrue(urlsplit(config["REDIS_URL"]).password == redis["REDISCLI_AUTH"])
            self.assertEqual(
                len({*roles.values(), redis["REDISCLI_AUTH"], app["DJANGO_SECRET_KEY"]}), 5
            )
            (target / "api.env").chmod(0o644)
            with self.assertRaises(SystemExit):
                check.private(target / "api.env")

    def test_preflight_stops_before_compose(self):
        with patch.dict(os.environ, {"PROD_IMAGE": "repository:latest"}):
            with self.assertRaisesRegex(SystemExit, "PROD_IMAGE"):
                check.check()
            os.environ["PROD_IMAGE"] = "registry/repo@sha256:" + "a" * 64
            os.environ["PROD_API_HOST"] = "localhost"
            with self.assertRaisesRegex(SystemExit, "PROD_API_HOST"):
                check.check()
            os.environ["PROD_API_HOST"] = "api.crack-demo.org"
            os.environ["PROD_RUNTIME"] = str(check.HERE)
            with self.assertRaisesRegex(SystemExit, "outside"):
                check.check()


class IOSBuildTests(unittest.TestCase):
    def test_plists_differ_only_in_local_network_permission(self):
        debug = plistlib.loads((IOS / "iosApp/Info-Debug.plist").read_bytes())
        release = plistlib.loads((IOS / "iosApp/Info.plist").read_bytes())
        self.assertEqual(debug.pop("NSAppTransportSecurity"), {"NSAllowsLocalNetworking": True})
        self.assertEqual(debug, release)
        self.assertEqual(release["CrackOrigin"], "$(CRACK_ORIGIN)")

    def test_origin_and_app_id_are_a_pair(self):
        local, public = "http://localhost:8000", "https://api.crack-demo.org"
        for configuration, suffix, origin, valid in [
            ("Debug", ".dev", local, True),
            ("Release", "", public, True),
            ("Debug", "", local, False),
            ("Release", ".dev", public, False),
            ("Debug", ".dev", public, False),
            ("Debug", ".dev", "http://127.0.0.1:65536", False),
            *(
                ("Release", "", bad, False)
                for bad in [
                    "",
                    local,
                    "https://localhost",
                    "https://127.0.0.1:18443",
                    "https://api.crack.invalid",
                    public + "/api/v1/",
                    public + "\n",
                    "https://u:p@test.org",
                ]
            ),
        ]:
            with self.subTest(configuration=configuration, suffix=suffix, origin=origin):
                result = subprocess.run(
                    ["/bin/sh", IOS / "validate-origin.sh"],
                    env={
                        "CONFIGURATION": configuration,
                        "PRODUCT_BUNDLE_IDENTIFIER": "app.crack.mobile" + suffix,
                        "CRACK_ORIGIN": origin,
                        "PATH": os.defpath,
                    },
                    stderr=subprocess.DEVNULL,
                )
                self.assertEqual(result.returncode == 0, valid)
