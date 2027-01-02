import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import release

COMMIT = "c" * 40
OLD = (f"{release.REGISTRY}@sha256:" + "a" * 64, "b" * 40)
NEXT = (f"{release.REGISTRY}@sha256:" + "d" * 64, COMMIT)


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path = Path(tmp.name)
        self.record = self.path / "release.json"

    def test_backup_is_fresh_and_for_the_active_release(self):
        record = dict(database="crack_prod", image=OLD[0], verified_at=10000, recovery_point="b/1")
        release.check_backup(record, OLD[0], 10020)
        for override in [
            {"database": "crack"},
            {"image": NEXT[0]},
            {"verified_at": 10021},
            {"verified_at": -86400},
            {"recovery_point": None},
            {"recovery_point": ""},
        ]:
            with self.subTest(override=override), self.assertRaises(SystemExit):
                release.check_backup(record | override, OLD[0], 10020)

    @patch("release.shutil.disk_usage")
    @patch("release.run", return_value="/var/lib/docker")
    def test_low_disk_blocks_before_cutover(self, run, usage):
        usage.return_value.free = 1024**3
        with self.assertRaisesRegex(SystemExit, "2 GiB"):
            release.check_space()
        usage.return_value.free = 3 * 1024**3
        release.check_space()

    @patch("release.run")
    def test_no_pull_without_both_attestations(self, run):
        run.side_effect = [None, subprocess.CalledProcessError(1, "gh")]
        with self.assertRaises(subprocess.CalledProcessError):
            release.verify(*NEXT, production=True)
        self.assertEqual(run.call_count, 2)
        for invocation in run.call_args_list:
            self.assertEqual(invocation.args[:3], ("gh", "attestation", "verify"))
            self.assertIn(COMMIT, invocation.args)
            self.assertIn("refs/heads/main", invocation.args)
            self.assertIn("--deny-self-hosted-runners", invocation.args)
        self.assertIn(release.APPROVAL, run.call_args.args)

    @patch("release.run")
    def test_foreign_images_and_floating_tags_never_reach_docker(self, run):
        for image in [
            "other:" + "a" * 64,
            release.REGISTRY + ":main",
            NEXT[0] + "x",
            NEXT[0].replace("srizan12", "other"),
        ]:
            with self.assertRaises(SystemExit):
                release.verify(image, COMMIT, production=False)
        run.assert_not_called()

    @patch("release.run", side_effect=subprocess.CalledProcessError(1, "migrate"))
    def test_failed_migration_cannot_switch_the_api(self, run):
        with self.assertRaises(subprocess.CalledProcessError):
            release.switch(self.path, "api", *NEXT, OLD, False)
        self.assertEqual(run.call_count, 1)
        self.assertEqual(run.call_args.args[-1], "migrate")
        self.assertEqual(json.loads(self.record.read_text())["phase"], "migrating")

    @patch("release.probe", side_effect=SystemExit("unhealthy"))
    @patch("release.running", return_value=NEXT)
    @patch("release.run")
    def test_probe_failure_preserves_recovery_target(self, run, running, probe):
        with self.assertRaises(SystemExit):
            release.switch(self.path, "api", *NEXT, OLD, False)
        self.assertEqual(run.call_count, 2)
        self.assertIn("--wait", run.call_args.args)
        info = json.loads(self.record.read_text())
        self.assertEqual(info["phase"], "switching")
        self.assertEqual(info["previous"], OLD[0])

    @patch("release.probe")
    @patch("release.running", return_value=OLD)
    @patch("release.run")
    def test_rollback_only_recreates_api_and_checks_health(self, run, running, probe):
        release.switch(self.path, "api", *OLD, NEXT, True)
        run.assert_called_once()
        self.assertNotIn("migrate", run.call_args.args)
        self.assertIn("--no-deps", run.call_args.args)
        self.assertEqual(run.call_args.args[-1], "api")
        probe.assert_called_once()
        self.assertEqual(json.loads(self.record.read_text())["phase"], "healthy")

    @patch("release.check.check")
    @patch("release.verify")
    @patch("release.running", return_value=NEXT)
    @patch("release.run", return_value=COMMIT)
    def test_unrecorded_rollback_rejected(self, run, running, verify, check):
        self.record.write_text(
            json.dumps({"previous": NEXT[0], "image": NEXT[0], "phase": "healthy"})
        )
        self.record.chmod(0o600)
        env = {"PROD_IMAGE": OLD[0], "PROD_RUNTIME": str(self.path), "PROD_API_HOST": "api"}
        with patch.dict(os.environ, env), self.assertRaises(SystemExit):
            release.production("rollback", OLD[0])
        verify.assert_not_called()

    @patch("release.bundle.docker", return_value='{"io.crack.postgres":"latest"}')
    def test_bundle_never_uses_floating_components(self, docker):
        with self.assertRaises(SystemExit):
            release.bundle.identities(NEXT[0])
        docker.assert_called_once()

    @patch("release.bundle.identities", return_value={"postgres": "sha256:" + "a" * 64})
    @patch("release.bundle.docker", side_effect=["pulled", "sha256:" + "b" * 64])
    def test_retagged_dependency_rejected_before_it_can_be_used(self, docker, identities):
        with self.assertRaisesRegex(SystemExit, "Incorrect postgres"):
            release.bundle.components(NEXT[0], "pull")
        self.assertEqual([call.args[0] for call in docker.call_args_list], ["pull", "image"])

    @patch("release.bundle.identities", return_value={"postgres": "sha256:" + "a" * 64})
    @patch("release.run", side_effect=["9" * 64, "sha256:" + "b" * 64])
    def test_different_running_service_stops_promotion(self, run, identities):
        with self.assertRaisesRegex(SystemExit, "separate prod-db"):
            release.check_services(NEXT[0])
        self.assertEqual(run.call_count, 2)

    @patch("release.verify")
    @patch("release.check_space")
    @patch("release.check.check")
    @patch("release.bundle.components")
    def test_prepare_only_records_service_digests(self, components, checked, space, verified):
        components.return_value = {
            name: f"{release.REGISTRY}@sha256:" + str(i) * 64
            for i, name in enumerate(release.bundle.SERVICES)
        }
        release.prepare(*NEXT, self.path)
        verified.assert_called_once_with(*NEXT, production=True)
        expected = {
            f"PROD_{name.upper()}_IMAGE={ref}" for name, ref in components.return_value.items()
        }
        self.assertEqual(set((self.path / "images.env").read_text().splitlines()), expected)
        self.assertFalse(self.record.exists())
