"""Bind each native API to the exact Docker config IDs of its three service images."""

import argparse
import json
import os
import re
import subprocess
from pathlib import Path

HERE = Path(__file__).resolve().parent
REGISTRY = "ghcr.io/srizan12/crack-api"
SERVICES = ("postgres", "redis", "nginx")


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True).strip()


def digest(value):
    if not isinstance(value, str) or not re.fullmatch(r"sha256:[a-f0-9]{64}", value):
        raise SystemExit("Expected an immutable image ID in the release bundle.")
    return value


def local_name(service, identity):
    return f"crack-service:{service}-{digest(identity)[7:]}"


def build():
    bases = json.loads((HERE / "services/bases.json").read_text())
    for name in SERVICES:
        base = bases[name]
        if not re.fullmatch(rf"{name}:[a-z0-9.-]+@sha256:[a-f0-9]{{64}}", base):
            raise SystemExit("Pin each official service image by digest.")
        secret = (
            ["--secret", f"id=build_ca,src={os.environ['BUILD_CA']}"]
            if os.getenv("BUILD_CA")
            else []
        )
        identity = digest(
            docker(
                "build",
                "--quiet",
                "--provenance=false",
                *secret,
                "--build-arg",
                f"BASE={base}",
                "--build-arg",
                f"SERVICE={name}",
                str(HERE / "services"),
            )
        )
        docker("tag", identity, local_name(name, identity))
        print(f"--label=io.crack.{name}={identity}")


def identities(image):
    labels = (
        json.loads(docker("image", "inspect", "--format", "{{json .Config.Labels}}", image)) or {}
    )
    return {name: digest(labels.get(f"io.crack.{name}")) for name in SERVICES}


def components(image, mode="local"):
    result = {}
    for name, identity in identities(image).items():
        local = local_name(name, identity)
        remote = f"{REGISTRY}:{name}-{identity[7:]}"
        if mode == "pull":
            # A mutable registry tag is only a locator. The signed API binds the expected ID.
            docker("pull", remote)
            if docker("image", "inspect", "--format", "{{.Id}}", remote) != identity:
                raise SystemExit(f"Incorrect {name} image returned by the registry.")
            docker("tag", identity, local)
            refs = json.loads(
                docker("image", "inspect", "--format", "{{json .RepoDigests}}", remote)
            )
            matches = [ref for ref in refs if ref.startswith(REGISTRY + "@sha256:")]
            if not matches:
                raise SystemExit(f"Missing registry digest for {name}.")
            result[name] = matches[0]
        else:
            if docker("image", "inspect", "--format", "{{.Id}}", local) != identity:
                raise SystemExit(f"Unexpected local image for {name}.")
            if mode == "push":
                docker("tag", identity, remote)
                docker("push", "--platform", "linux/" + os.environ["ARCH"], remote)
            result[name] = local
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("build", "local", "pull", "push"))
    parser.add_argument("image", nargs="?")
    args = parser.parse_args()
    if args.command == "build":
        build()
    elif not args.image:
        parser.error("Provide the tested API image.")
    else:
        print(json.dumps(components(args.image, args.command)))
