"""Deployment boundaries. Run before Django opens a database or channel connection."""

import os
from urllib.parse import parse_qs, urlsplit

from django.core.exceptions import ImproperlyConfigured

LOCAL = {"localhost", "127.0.0.1", "[::1]", "::1"}
CHANNELS = {"dev": "crack_dev", "qa": "private_stage7", "prod": "crack_prod"}


def environment(debug):
    # Preserve legacy local .env files. Never infer a deployment from DEBUG=0.
    name = os.getenv("CRACK_ENV", "dev" if debug else "")
    if name not in CHANNELS or debug != (name == "dev"):
        raise ImproperlyConfigured("Choose CRACK_ENV=dev (debug), qa or prod (non-debug).")
    return name


def validate_boundary(name, hosts, secret, database, redis_url, proxies):
    def require(condition, field):
        if not condition:
            raise ImproperlyConfigured(f"{field} does not match the {name} environment.")

    require(secret.startswith("prod-") == (name == "prod"), "DJANGO_SECRET_KEY")
    require(os.getenv("CHANNEL_PREFIX", CHANNELS[name]) == CHANNELS[name], "CHANNEL_PREFIX")
    require(database["ENGINE"] == "django.db.backends.postgresql", "DATABASE_URL")
    try:
        redis = urlsplit(redis_url)
        redis_host = redis.hostname
        options = parse_qs(redis.query, keep_blank_values=True)
    except ValueError:
        raise ImproperlyConfigured("Invalid REDIS_URL.") from None
    db_options = database.get("OPTIONS", {})
    require(
        not {"host", "hostaddr", "dbname", "service", "user"} & db_options.keys(), "DATABASE_URL"
    )
    if name == "dev":
        require(
            database["HOST"] in LOCAL | {"db"}
            and database["NAME"] == "crack"
            and database["USER"] == "crack",
            "DEV database",
        )
        require(
            redis_host in LOCAL | {"redis"} and redis.scheme == "redis" and not options, "DEV Redis"
        )
        return

    require(proxies, "TRUSTED_PROXY_CIDRS")
    role = {"api": "crack_app", "migrate": "crack_migrator"}.get(os.getenv("CRACK_PROCESS", "api"))
    require(role and database["USER"] == role, "database login")
    if name == "qa":
        require(set(hosts) <= LOCAL, "DJANGO_ALLOWED_HOSTS")
        require(database["HOST"] == "db" and database["NAME"] == "crack", "QA database")
        require(redis_host == "redis" and redis.scheme == "redis" and not options, "QA Redis")
        return

    host = hosts[0]
    suffix = host.rsplit(".", 1)[-1]
    require(
        len(hosts) == 1
        and "." in host
        and suffix.isalpha()
        and len(suffix) >= 2
        and suffix not in {"invalid", "local", "localhost", "test", "internal", "example"},
        "production hostname",
    )
    require(
        database["NAME"] == "crack_prod"
        and database["HOST"] == "prod-db"
        and db_options == {"sslmode": "verify-full", "sslrootcert": "/run/crack/ca.pem"},
        "production database",
    )
    require(
        redis.scheme == "rediss"
        and redis_host == "prod-redis"
        and redis.path == "/0"
        and options == {"ssl_ca_certs": ["/run/crack/ca.pem"]},
        "production Redis",
    )
