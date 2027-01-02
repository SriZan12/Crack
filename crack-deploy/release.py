"""Operator-side release of one attested image. No credentials travel through Actions."""

import argparse
import fcntl
import json
import os
import re
import shutil
import socket
import subprocess
import time
from pathlib import Path

import bundle
import check
from check import HERE, private, require

REPO = "SriZan12/Crack"
REGISTRY = bundle.REGISTRY
APPROVAL = f"https://github.com/{REPO}/production-approval/v1"
COMPOSE = (
    "docker",
    "compose",
    "--project-name",
    "crack-prod",
    "--env-file",
    os.devnull,
    "-f",
    "compose.prod.yaml",
)


def run(*args, capture=False, **kwargs):
    result = subprocess.run(
        args, cwd=HERE, check=True, text=True, stdout=subprocess.PIPE if capture else None, **kwargs
    )
    if capture:
        return result.stdout.strip()


def validate_image(image):
    require(
        re.fullmatch(re.escape(REGISTRY) + r"@sha256:[0-9a-f]{64}", image),
        "Use the exact Crack GHCR index digest.",
    )


def check_space():
    # Single, local Linux Docker host. Stop before any database or serving-container change.
    directory = run("docker", "info", "--format", "{{.DockerRootDir}}", capture=True)
    require(
        directory and shutil.disk_usage(directory).free >= 2 * 1024**3,
        "Reserve at least 2 GiB on the Docker filesystem before switching images.",
    )


def verify(image, commit, production):
    validate_image(image)
    require(re.fullmatch("[0-9a-f]{40}", commit), "Expected the full source commit.")
    args = [
        "gh",
        "attestation",
        "verify",
        f"oci://{image}",
        "--repo",
        REPO,
        "--source-ref",
        "refs/heads/main",
        "--source-digest",
        commit,
        "--deny-self-hosted-runners",
        "--signer-workflow",
    ]
    run(*args, f"{REPO}/.github/workflows/backend.yml")
    if production:
        run(*args, f"{REPO}/.github/workflows/promote.yml", "--predicate-type", APPROVAL)
    run("docker", "pull", image)
    label = run(
        "docker",
        "image",
        "inspect",
        "--format",
        '{{index .Config.Labels "org.opencontainers.image.revision"}}',
        image,
        capture=True,
    )
    require(label == commit, "Unexpected image revision.")


def read_record(path):
    private(path)
    try:
        data = json.loads(path.read_bytes())
    except (ValueError, OSError):
        raise SystemExit(f"Invalid {path.name}") from None
    require(isinstance(data, dict), f"Invalid {path.name}")
    return data


def check_backup(record, current, now):
    # Recorded by the independent backup operator after verifying the remote copy.
    timestamp = record.get("verified_at")
    require(
        record.get("database") == "crack_prod"
        and record.get("image") == current
        and type(timestamp) is int
        and 0 <= now - timestamp <= 86400
        and isinstance(record.get("recovery_point"), str)
        and re.fullmatch(r"[a-zA-Z0-9._/-]{1,180}", record["recovery_point"]),
        "Require a verified production recovery point for this image within 24 hours.",
    )


def running():
    container = run(*COMPOSE, "ps", "--all", "-q", "api", capture=True)
    require(
        re.fullmatch("[a-f0-9]{12,64}", container),
        "Expected one provisioned API service. Use the bootstrap runbook for a new host.",
    )
    image = run("docker", "inspect", "-f", "{{.Config.Image}}", container, capture=True)
    validate_image(image)
    revision = run(
        "docker",
        "inspect",
        "-f",
        '{{index .Config.Labels "org.opencontainers.image.revision"}}',
        container,
        capture=True,
    )
    require(re.fullmatch("[a-f0-9]{40}", revision), "Missing baseline image revision.")
    return image, revision


def probe(host, directory):
    """Connect through local ingress with normal TLS hostname and CA checks."""
    from websockets.sync.client import connect

    credentials = read_record(directory / "probe.json")
    token, thread = credentials.get("access"), credentials.get("thread")
    require(
        isinstance(token, str)
        and re.fullmatch(r"[a-zA-Z0-9._~:+/-]+=*", token)
        and type(thread) is int
        and thread > 0,
        "Supply a short-lived pilot probe session.",
    )
    auth = {"Authorization": "Bearer " + token, "X-Crack-Environment": "prod"}
    for path in ("/health/live/", "/api/v1/me/"):
        code = run(
            "curl",
            "--disable",
            "--silent",
            "--show-error",
            "--noproxy",
            "*",
            "--max-time",
            "12",
            "--resolve",
            f"{host}:19443:127.0.0.1",
            "--output",
            os.devnull,
            "-w",
            "%{http_code}",
            "--header",
            "@-",
            f"https://{host}:19443{path}",
            capture=True,
            input="".join(f"{key}: {value}\n" for key, value in auth.items()),
        )
        require(code == "200", f"Production probe failed for {path}.")
    with connect(
        f"wss://{host}:19443/ws/v1/cracks/{thread}/?after=0",
        sock=socket.create_connection(("127.0.0.1", 19443), timeout=12),
        proxy=None,
        additional_headers=auth,
        open_timeout=12,
        close_timeout=2,
    ) as stream:
        require(json.loads(stream.recv(timeout=10))["type"] == "ready", "Socket was not ready.")


def save_state(directory, record):
    pending = directory / "release.tmp"
    with pending.open("x") as out:
        json.dump(record, out)
        out.flush()
        os.fsync(out.fileno())
    pending.replace(directory / "release.json")


def switch(directory, host, image, revision, previous, rollback):
    # The existing DB, Redis, roles and edge stay up. Never implicitly recreate dependencies.
    state = {
        "image": image,
        "revision": revision,
        "previous": previous[0],
        "previous_revision": previous[1],
        "started": int(time.time()),
        "phase": "migrating",
    }
    if not rollback:
        save_state(directory, state)
        run(*COMPOSE, "run", "--rm", "--no-deps", "migrate")
    state["phase"] = "switching"
    save_state(directory, state)
    run(
        *COMPOSE,
        "up",
        "-d",
        "--no-deps",
        "--no-build",
        "--force-recreate",
        "--wait",
        "--wait-timeout",
        "150",
        "api",
    )
    require(running() == (image, revision), "Running image differs from the approved image.")
    probe(host, directory)
    state["phase"] = "healthy"
    save_state(directory, state)


def prepare(image, revision, directory):
    # Pull the tested native companions, then write only immutable registry references.
    check_space()
    verify(image, revision, production=True)
    services = bundle.components(image, mode="pull")
    pending = directory / "images.tmp"
    with pending.open("x") as out:
        for name in bundle.SERVICES:
            ref = services[name]
            validate_image(ref)
            print(f"PROD_{name.upper()}_IMAGE={ref}", file=out)
    pending.replace(directory / "images.env")
    check.check()


def check_services(image):
    # Changing persistent services requires separate maintenance and restore validation.
    expected = bundle.identities(image)
    for name, service in (("postgres", "prod-db"), ("redis", "prod-redis"), ("nginx", "edge")):
        identifier = run(*COMPOSE, "ps", "-q", service, capture=True)
        require(re.fullmatch("[a-f0-9]{12,64}", identifier), f"Expected one running {service}.")
        actual = run("docker", "inspect", "--format", "{{.Image}}", identifier, capture=True)
        require(actual == expected[name], f"Schedule a separate {service} update before release.")


def production(action, confirm):
    image, host = os.environ.get("PROD_IMAGE", ""), os.environ.get("PROD_API_HOST", "")
    validate_image(image)
    check.check(check_images=action != "prepare")
    directory = Path(os.environ["PROD_RUNTIME"])
    with (directory / "release.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        rollback = action == "rollback"
        revision = run("git", "rev-parse", "HEAD", capture=True)
        if action == "prepare":
            return prepare(image, revision, directory)
        previous = running()
        history = directory / "release.json"
        if rollback:
            record = read_record(history)
            require(
                record.get("image") == previous[0]
                and record.get("previous") == image
                and record.get("phase") in ("healthy", "switching"),
                "Rollback is limited to the recorded previous release.",
            )
            revision = record["previous_revision"]
        else:
            require(previous[0] != image, "This image is already running.")
            if history.exists():
                record = read_record(history)
                require(
                    record.get("phase") == "healthy" and record.get("image") == previous[0],
                    "Unresolved prior release. Review state and schema before retrying.",
                )
            check_backup(read_record(directory / "backup.json"), previous[0], time.time())
        check_space()
        verify(image, revision, production=True)
        if not rollback:
            check_services(image)
            probe(host, directory)
            run(
                *COMPOSE,
                "run",
                "--rm",
                "--no-deps",
                "migrate",
                "python",
                "manage.py",
                "migrate",
                "--plan",
            )
        if action == "plan":
            return
        require(confirm == image, "Confirm the exact digest and compatible schema.")
        require(running() == previous, "The active release changed.")
        check_space()
        switch(directory, host, image, revision, previous, rollback)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("dev", "prepare", "plan", "apply", "rollback"))
    parser.add_argument("--confirm-compatible-image")
    args = parser.parse_args()
    os.umask(0o077)
    require(not run("git", "status", "--porcelain", capture=True), "Use a clean reviewed checkout.")
    if args.action == "dev":
        image = os.environ.get("DEV_IMAGE", "")
        verify(image, run("git", "rev-parse", "HEAD", capture=True), production=False)
        bundle.components(image, mode="pull")
        run("./accept.py", image)
    else:
        production(args.action, args.confirm_compatible_image)


if __name__ == "__main__":
    main()
