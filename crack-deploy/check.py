"""Validate the host's release inputs without pulling an image or starting services."""

import os
import re
import ssl
import subprocess
from pathlib import Path

HERE = Path(__file__).resolve().parent


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def private(path, directory=False):
    mode = 0o700 if directory else 0o600
    require(
        not path.is_symlink()
        and (path.is_dir() if directory else path.is_file())
        and path.stat().st_uid == os.getuid()
        and path.stat().st_mode & 0o777 == mode,
        f"Expected an operator-owned {path.name} with mode {mode:o}.",
    )


def check(check_images=True):
    image = os.environ.get("PROD_IMAGE", "")
    require(
        re.fullmatch(r"[a-z0-9./:_-]+@sha256:[0-9a-f]{64}", image),
        "Set PROD_IMAGE to a reviewed registry image pinned by digest.",
    )
    host = os.environ.get("PROD_API_HOST", "")
    require(
        len(host) <= 253
        and re.fullmatch(r"([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}", host)
        and host.rsplit(".", 1)[-1]
        not in {"invalid", "localhost", "local", "test", "example", "internal"},
        "Set PROD_API_HOST to a single public DNS name.",
    )
    directory = Path(os.environ.get("PROD_RUNTIME", ""))
    require(
        directory.is_absolute()
        and directory == directory.resolve()
        and not directory.is_relative_to(HERE.parent),
        "Choose an absolute private runtime directory outside the checkout.",
    )
    private(directory, directory=True)
    for name in ("api", "migrate", "db", "roles", "redis"):
        private(directory / f"{name}.env")
    ca = directory / "ca.pem"
    require(
        ca.is_file() and not ca.is_symlink() and ca.stat().st_mode & 0o777 == 0o644,
        "Install the data CA as ca.pem with mode 644.",
    )
    for service, dns in (("db", "prod-db"), ("redis", "prod-redis"), ("edge", host)):
        identity = directory / service
        private(identity, directory=True)
        key, cert = identity / "server.key", identity / "server.pem"
        private(key)
        require(cert.is_file() and not cert.is_symlink(), f"Missing {service} certificate.")
        try:
            ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER).load_cert_chain(cert, key, password="")
        except (ValueError, OSError):
            raise SystemExit(f"Check the {service} certificate and key pair.") from None
        trust = (
            ["-untrusted", cert]
            if service == "edge"
            else ["-CAfile", ca, "-no-CApath", "-no-CAstore"]
        )
        subprocess.run(
            ["openssl", "verify", "-purpose", "sslserver", "-verify_hostname", dns, *trust, cert],
            check=True,
            stdout=subprocess.DEVNULL,
        )
    if not check_images:
        return
    service_file = directory / "images.env"
    private(service_file)
    records = dict(line.split("=", 1) for line in service_file.read_text().splitlines())
    require(
        set(records) == {"PROD_POSTGRES_IMAGE", "PROD_REDIS_IMAGE", "PROD_NGINX_IMAGE"},
        "Run release.py prepare for this host.",
    )
    for key, value in records.items():
        require(
            re.fullmatch(r"ghcr\.io/srizan12/crack-api@sha256:[0-9a-f]{64}", value),
            "Unexpected service digest. Re-run release.py prepare.",
        )
        os.environ[key] = value
    subprocess.run(
        [
            "docker",
            "compose",
            "--env-file",
            os.devnull,
            "--project-name",
            "crack-prod",
            "-f",
            "compose.prod.yaml",
            "config",
            "--quiet",
        ],
        check=True,
        cwd=HERE,
    )
    print("Release inputs and Compose structure passed. No services started.")


if __name__ == "__main__":
    check()
