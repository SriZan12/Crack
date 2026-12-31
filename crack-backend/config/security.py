"""Validate settings before opening a network connection. Never echo a secret URL."""

import os
import re
from ipaddress import ip_address, ip_network
from urllib.parse import parse_qs, urlsplit

import dj_database_url
from django.core.exceptions import ImproperlyConfigured


def flag(name, default=False):
    value = os.getenv(name, "1" if default else "0")
    if value not in {"0", "1"}:
        raise ImproperlyConfigured(f"{name} must be 0 or 1.")
    return value == "1"


def networks(name, *, default=""):
    value = os.getenv(name, default)
    if not value:
        return ()
    try:
        return tuple(ip_network(item.strip()) for item in value.split(","))
    except ValueError:
        raise ImproperlyConfigured(f"{name} must contain IP addresses or CIDRs.") from None


def allowed_hosts(debug):
    raw = os.getenv("DJANGO_ALLOWED_HOSTS", "localhost,127.0.0.1" if debug else "")
    hosts = [host.strip().lower() for host in raw.split(",")]
    for host in hosts:
        try:
            if host.startswith("[") and host.endswith("]"):
                if ip_address(host[1:-1]).version == 6 and "%" not in host:
                    continue
            elif ip_address(host).version == 4:
                continue
        except ValueError:
            pass
        if len(host) > 253 or not all(
            re.fullmatch(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", label)
            for label in host.split(".")
        ):
            raise ImproperlyConfigured("Set DJANGO_ALLOWED_HOSTS to exact hostnames or IPs.")
    return hosts


def database_config(url):
    try:
        return dj_database_url.parse(url)
    except ValueError:
        raise ImproperlyConfigured("Invalid DATABASE_URL.") from None


def validate_services(hosts, database, redis_url, registration_networks):
    private_rehearsal = set(hosts) <= {"localhost", "127.0.0.1", "[::1]"}
    if not private_rehearsal and any(net.prefixlen == 0 for net in registration_networks):
        raise ImproperlyConfigured("Use restricted REGISTRATION_CIDRS for pilot enrollment.")
    if database["ENGINE"] != "django.db.backends.postgresql" or not all(
        database.get(field) for field in ("HOST", "NAME", "USER", "PASSWORD")
    ):
        raise ImproperlyConfigured("DATABASE_URL must specify authenticated PostgreSQL.")
    if not private_rehearsal and database.get("OPTIONS", {}).get("sslmode") != "verify-full":
        raise ImproperlyConfigured("DATABASE_URL requires sslmode=verify-full.")
    try:
        redis = urlsplit(redis_url)
        options = parse_qs(redis.query, keep_blank_values=True)
        if (
            redis.port == 0
            or not redis.hostname
            or not redis.password
            or redis.scheme not in {"redis", "rediss"}
        ):
            raise ValueError
        if not private_rehearsal and redis.scheme != "rediss":
            raise ValueError
        if redis.scheme == "rediss" and (
            options.get("ssl_cert_reqs", ["required"]) != ["required"]
            or options.get("ssl_check_hostname", ["true"]) != ["true"]
        ):
            raise ValueError
    except ValueError:
        raise ImproperlyConfigured("Set an authenticated REDIS_URL with verified TLS.") from None
