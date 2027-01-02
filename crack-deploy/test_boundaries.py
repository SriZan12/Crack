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
                        "CRACK_ENVIRONMENT": "dev" if configuration == "Debug" else "prod",
                        "PATH": os.defpath,
                    },
                    stderr=subprocess.DEVNULL,
                )
                self.assertEqual(result.returncode == 0, valid)


    def test_cloud_origins_are_environment_bound(self):
        cases = [
            ("CloudDev", ".clouddev", "cloud-dev", "https://dev.crack-demo.org", True),
            ("Rehearsal", ".rehearsal", "rehearsal", "https://rehearsal.crack-demo.org", True),
            ("CloudDev", ".clouddev", "prod", "https://dev.crack-demo.org", False),
            ("Rehearsal", ".clouddev", "rehearsal", "https://rehearsal.crack-demo.org", False),
            ("CloudDev", ".clouddev", "cloud-dev", "http://localhost:8000", False),
        ]
        for configuration, suffix, environment, origin, valid in cases:
            with self.subTest(configuration=configuration, suffix=suffix, environment=environment, origin=origin):
                env = {"CONFIGURATION": configuration, "PRODUCT_BUNDLE_IDENTIFIER": "app.crack.mobile" + suffix, "CRACK_ENVIRONMENT": environment, "CRACK_ORIGIN": origin, "PATH": os.defpath}
                result = subprocess.run(["/bin/sh", IOS / "validate-origin.sh"], env=env, stderr=subprocess.DEVNULL)
                self.assertEqual(result.returncode == 0, valid)
                if valid:
                    env["CRACK_PROD_ORIGIN"] = origin
                    self.assertNotEqual(subprocess.run(["/bin/sh", IOS / "validate-origin.sh"], env=env, stderr=subprocess.DEVNULL).returncode, 0)

    def test_xcode_cloud_framework_mapping(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            src = root / "iosApp"
            src.mkdir()
            (src / "validate-origin.sh").write_text((IOS / "validate-origin.sh").read_text())
            gradle = root / "gradlew"
            gradle.write_text('#!/bin/sh\nprintf "%s\\n" "${KOTLIN_FRAMEWORK_BUILD_TYPE-unset}" "$@"\n')
            gradle.chmod(0o755)
            for config, suffix, environment in [("CloudDev", ".clouddev", "cloud-dev"), ("Rehearsal", ".rehearsal", "rehearsal")]:
                env = {"SRCROOT": str(src), "CONFIGURATION": config, "PRODUCT_BUNDLE_IDENTIFIER": "app.crack.mobile" + suffix, "CRACK_ENVIRONMENT": environment, "CRACK_ORIGIN": "https://dev.crack-demo.org", "PATH": os.defpath, "KOTLIN_FRAMEWORK_BUILD_TYPE": "debug"}
                result = subprocess.run(["/bin/sh", IOS / "build-kotlin.sh"], env=env, capture_output=True, text=True)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual(result.stdout.splitlines(), ["release", ":composeApp:embedAndSignAppleFrameworkForXcode", "-PKOTLIN_FRAMEWORK_BUILD_TYPE=release"])
