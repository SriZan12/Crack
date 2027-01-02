"""Create a private staging identity once. Never overwrite a deployed identity."""

import os
import secrets
import subprocess
import tempfile
from pathlib import Path

base = Path(__file__).resolve().parent
state = base / ".state"
os.umask(0o077)


def run(*args):
    subprocess.run(args, cwd=work, check=True)


if state.exists():
    raise SystemExit("Staging is already initialized. Keep its original private identity.")

with tempfile.TemporaryDirectory(prefix=".state-", dir=base) as tmp:
    work = Path(tmp)
    for folder in ("tls", "res/raw"):
        (work / folder).mkdir(parents=True)
    (work / "stack.env").write_text(
        f"STAGE_ADMIN={secrets.token_hex(32)}\n"
        f"STAGE_MIGRATOR={secrets.token_hex(32)}\n"
        f"STAGE_APP={secrets.token_hex(32)}\n"
        f"STAGE_REDIS={secrets.token_hex(32)}\n"
        f"STAGE_SECRET={secrets.token_urlsafe(64)}\n"
    )
    (work / "signing.pass").write_text(secrets.token_hex(24) + "\n")
    public = "res/raw/crack_stage_ca.pem"
    run(
        "openssl",
        "req",
        "-new",
        "-x509",
        "-newkey",
        "ec",
        "-pkeyopt",
        "ec_paramgen_curve:P-256",
        "-nodes",
        "-days",
        "730",
        "-keyout",
        "ca.key",
        "-out",
        public,
        "-subj",
        "/CN=Crack private staging CA",
        "-addext",
        "basicConstraints=critical,CA:TRUE,pathlen:0",
        "-addext",
        "keyUsage=critical,keyCertSign,cRLSign",
    )
    run(
        "openssl",
        "req",
        "-new",
        "-newkey",
        "ec",
        "-pkeyopt",
        "ec_paramgen_curve:P-256",
        "-nodes",
        "-keyout",
        "tls/server.key",
        "-out",
        "server.csr",
        "-subj",
        "/CN=127.0.0.1",
    )
    (work / "tls.ext").write_text(
        "basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature\n"
        "extendedKeyUsage=serverAuth\nsubjectAltName=IP:127.0.0.1\n"
    )
    run(
        "openssl",
        "x509",
        "-req",
        "-in",
        "server.csr",
        "-CA",
        public,
        "-CAkey",
        "ca.key",
        "-CAserial",
        "ca.srl",
        "-CAcreateserial",
        "-days",
        "180",
        "-extfile",
        "tls.ext",
        "-out",
        "tls/server.pem",
    )
    run(
        "openssl",
        "verify",
        "-verify_ip",
        "127.0.0.1",
        "-CAfile",
        public,
        "tls/server.pem",
    )
    run(
        "keytool",
        "-genkeypair",
        "-alias",
        "crack-stage",
        "-keyalg",
        "RSA",
        "-keysize",
        "3072",
        "-validity",
        "3650",
        "-dname",
        "CN=Crack private staging",
        "-storetype",
        "PKCS12",
        "-keystore",
        "staging.p12",
        "-storepass:file",
        "signing.pass",
    )
    # This public trust store contains only the local CA certificate.
    run(
        "keytool",
        "-importcert",
        "-alias",
        "crack-stage",
        "-noprompt",
        "-file",
        public,
        "-keystore",
        "trust.p12",
        "-storetype",
        "PKCS12",
        "-storepass",
        "changeit",
    )
    work.rename(state)
print("Private staging identity created. Keep .state on the staging host.")
