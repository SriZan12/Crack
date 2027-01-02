"""Create one host's credential files, never an image, deployment or public certificate."""

import argparse
import os
import secrets
from pathlib import Path


def initialize(directory: Path):
    directory = directory.resolve()
    if directory.is_relative_to(Path(__file__).resolve().parents[1]):
        raise ValueError("Choose a private runtime directory outside the checkout.")
    directory.mkdir(mode=0o700, exist_ok=False)
    admin, migration, app, redis, key = (secrets.token_hex(40) for _ in range(5))

    def write(name, **values):
        path = directory / f"{name}.env"
        with path.open("x") as file:
            path.chmod(0o600)
            for field, value in values.items():
                print(f"{field}={value}", file=file)

    write("db", POSTGRES_PASSWORD=admin)
    write("roles", PGPASSWORD=admin, CRACK_MIGRATOR_PASSWORD=migration, CRACK_APP_PASSWORD=app)
    write("redis", REDISCLI_AUTH=redis)
    for service, role, password in (
        ("api", "crack_app", app),
        ("migrate", "crack_migrator", migration),
    ):
        write(
            service,
            DJANGO_SECRET_KEY=f"prod-{key}",
            DATABASE_URL=f"postgresql://{role}:{password}@prod-db:5432/crack_prod"
            "?sslmode=verify-full&sslrootcert=/run/crack/ca.pem",
            REDIS_URL=f"rediss://:{redis}@prod-redis:6379/0?ssl_ca_certs=/run/crack/ca.pem",
        )
    for name in ("db", "redis", "edge"):
        (directory / name).mkdir(mode=0o700)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    os.umask(0o077)
    initialize(parser.parse_args().directory)
    print("Credentials initialized. Install the CA and service certificates separately.")
