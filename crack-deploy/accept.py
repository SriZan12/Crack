#!/usr/bin/env python3
"""Verify a preloaded image in a disposable TLS project without touching private QA."""

import argparse
import json
import os
import secrets
import shutil
import subprocess
import tempfile
from pathlib import Path

import bundle


def accept(image):
    root = Path(__file__).resolve().parent.parent
    if bundle.docker("image", "inspect", "--format", "{{.Config.User}}", image) != "crack":
        raise SystemExit("Expected the unprivileged API container user.")
    env = os.environ.copy()
    for key in ("COMPOSE_FILE", "COMPOSE_PROJECT_NAME", "COMPOSE_PROFILES"):
        env.pop(key, None)
    env.update(
        CRACK_QA_PROJECT="crack-ci-" + secrets.token_hex(6),
        CRACK_QA_IMAGE=image,
        CRACK_QA_NET="87",
        CRACK_QA_PORT="18543",
        PYTHON=str(root / "crack-backend/.venv/bin/python"),
    )
    images = bundle.components(image)
    overrides = {
        key: {"image": images[name], "pull_policy": "never"}
        for key, name in (
            ("db", "postgres"),
            ("roles", "postgres"),
            ("redis", "redis"),
            ("edge", "nginx"),
        )
    }
    with tempfile.TemporaryDirectory(prefix="crack-qa-") as name:
        temp = Path(name)
        qa = temp / "crack-staging"
        qa.mkdir()
        for path in (
            "init.py",
            "stage",
            "restore-check",
            "verify.py",
            "nginx.conf",
            "compose.yaml",
        ):
            shutil.copy2(root / "crack-staging" / path, qa)
        scripts = temp / "crack-backend/scripts"
        scripts.mkdir(parents=True)
        shutil.copy2(root / "crack-backend/scripts/db-init.sh", scripts)

        def run(*args):
            subprocess.run(args, cwd=qa, check=True, env=env)

        run("./stage", "init")
        (qa / ".state/rehearsal").write_text(json.dumps({"services": overrides}))
        try:
            run("./stage", "compose", "up", "--no-build", "--wait", "--wait-timeout", "240", "-d")
            run("./stage", "verify")
            run("./restore-check")
        finally:
            run("./stage", "compose", "down", "--timeout", "5", "--volumes")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("image")
    accept(parser.parse_args().image)
