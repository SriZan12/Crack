from importlib.util import find_spec, module_from_spec
from ipaddress import ip_network

import pytest
from django.core.exceptions import ImproperlyConfigured

from accounts.models import User

from .conftest import client


@pytest.fixture
def production(monkeypatch):
    env = {
        "CRACK_ENV": "prod",
        "DJANGO_DEBUG": "0",
        "DJANGO_SECRET_KEY": "prod-" + "test-fixture-only-abc123" * 3,
        "DJANGO_ALLOWED_HOSTS": "api.crack-demo.org",
        "DATABASE_URL": "postgresql://crack_app:pass@prod-db/crack_prod?sslmode=verify-full&sslrootcert=/run/crack/ca.pem",
        "REDIS_URL": "rediss://:pass@prod-redis:6379/0?ssl_ca_certs=/run/crack/ca.pem",
        "CHANNEL_PREFIX": "crack_prod",
        "TRUST_TLS_PROXY": "1",
        "TRUSTED_PROXY_CIDRS": "10.0.0.8/32",
    }
    monkeypatch.delenv("REGISTRATION_CIDRS", raising=False)
    for key, value in env.items():
        monkeypatch.setenv(key, value)

    def load():
        spec = find_spec("config.settings")
        module = module_from_spec(spec)
        spec.loader.exec_module(module)
        return vars(module)

    return load


def test_production_defaults(production):
    values = production()
    assert not values["DEBUG"]
    assert not values["REGISTRATION_NETWORKS"]
    assert values["SESSION_COOKIE_SECURE"] and values["CSRF_COOKIE_SECURE"]
    assert values["SECURE_SSL_REDIRECT"] and values["SECURE_HSTS_SECONDS"] > 0
    assert values["REST_FRAMEWORK"]["NUM_PROXIES"] == 0


@pytest.mark.parametrize(
    "name,value",
    [
        ("DJANGO_SECRET_KEY", "local-" + "sample" * 10),
        ("DJANGO_SECRET_KEY", "x" * 64),
        ("CRACK_ENV", ""),
        ("CRACK_ENV", "production"),
        ("CRACK_ENV", "dev"),
        ("CRACK_ENV", "qa"),
        ("CRACK_PROCESS", "migrate"),
        ("DJANGO_DEBUG", "1"),
        ("DJANGO_DEBUG", "true"),
        ("DJANGO_ALLOWED_HOSTS", "127.0.0.1"),
        ("DJANGO_ALLOWED_HOSTS", "api.crack.invalid"),
        ("DJANGO_SECRET_KEY", "qa-only-key-abc" * 5),
        ("CHANNEL_PREFIX", "crack_dev"),
        ("CHANNEL_PREFIX", "private_stage7"),
        (
            "DATABASE_URL",
            "postgresql://crack_app:pass@db/crack_prod?sslmode=verify-full&sslrootcert=/run/crack/ca.pem",
        ),
        (
            "DATABASE_URL",
            "postgresql://crack_app:pass@prod-db/crack_prod?sslmode=verify-full&sslrootcert=/run/crack/ca.pem&host=db",
        ),
        ("REDIS_URL", "rediss://:pass@redis/0?ssl_ca_certs=/run/crack/ca.pem"),
        ("DJANGO_ALLOWED_HOSTS", ""),
        ("DJANGO_ALLOWED_HOSTS", "localhost,*"),
        ("DJANGO_ALLOWED_HOSTS", ".example.test"),
        ("DJANGO_ALLOWED_HOSTS", "https://example.test"),
        ("DJANGO_ALLOWED_HOSTS", "api.crack-demo.org:8443"),
        ("TRUSTED_PROXY_CIDRS", ""),
        ("TRUSTED_PROXY_CIDRS", "0.0.0.0/0"),
        ("TRUST_TLS_PROXY", "0"),
        ("REGISTRATION_CIDRS", "invalid"),
        ("REGISTRATION_CIDRS", "0.0.0.0/0"),
        ("REGISTRATION_CIDRS", "::/0"),
        ("DATABASE_URL", "invalid://user:pass@db/crack"),
        ("DATABASE_URL", ""),
        ("DATABASE_URL", "sqlite:///tmp/foo"),
        ("DATABASE_URL", "postgresql://api:pass@db/crack?sslmode=require"),
        ("REDIS_URL", ""),
        ("REDIS_URL", "rediss://:pass@redis:invalid"),
        ("REDIS_URL", "redis://:pass@redis:6379"),
        ("REDIS_URL", "rediss://:pass@redis:6379?ssl_cert_reqs=none"),
        ("REDIS_URL", "rediss://:pass@redis:6379?ssl_check_hostname=false"),
        ("CHANNEL_PREFIX", ""),
    ],
)
def test_fail_closed(production, monkeypatch, name, value):
    monkeypatch.setenv(name, value)
    with pytest.raises(ImproperlyConfigured) as error:
        production()
    assert "pass@" not in str(error.value)


@pytest.fixture
def edge(settings):
    settings.TRUSTED_PROXIES = (ip_network("10.0.0.8"),)
    settings.SECURE_SSL_REDIRECT = True
    settings.SECURE_PROXY_SSL_HEADER = ("HTTP_X_FORWARDED_PROTO", "https")
    return {
        "REMOTE_ADDR": "10.0.0.8",
        "HTTP_X_FORWARDED_PROTO": "https",
        "HTTP_X_FORWARDED_FOR": "192.0.2.1",
    }


def test_one_trusted_hop_only(edge):
    api = client()
    assert api.get("/health/live/", **edge).status_code == 200
    for override in [
        {"REMOTE_ADDR": "10.0.0.9"},
        {"HTTP_X_FORWARDED_FOR": ""},
        {"HTTP_X_FORWARDED_FOR": "bad"},
        {"HTTP_X_FORWARDED_FOR": "192.0.2.1, 10.0.0.8"},
        {"HTTP_X_FORWARDED_PROTO": "https,http"},
        {"HTTP_X_FORWARDED_PROTO": "http"},
    ]:
        assert api.get("/health/live/", **(edge | override)).status_code == 403
    assert api.get("/health/live/", HTTP_HOST="wrong.example", **edge).status_code == 400


def login(api, **headers):
    return api.post("/api/v1/auth/login/", {}, format="json", **headers)


def test_distinct_clients_behind_edge_have_distinct_limits(edge):
    api = client()
    for _ in range(12):
        assert login(api, **edge).status_code == 400
    limited = login(api, **edge)
    assert limited.status_code == 429 and int(limited["Retry-After"]) > 0
    assert login(api, **(edge | {"HTTP_X_FORWARDED_FOR": "::ffff:192.0.2.1"})).status_code == 429
    assert login(api, **(edge | {"HTTP_X_FORWARDED_FOR": "192.0.2.2"})).status_code == 400


def test_direct_client_cannot_change_ip_bucket():
    api = client()
    for n in range(13):
        response = login(api, HTTP_X_FORWARDED_FOR=f"192.0.2.{n}")
        assert response.status_code == (400 if n < 12 else 429)


@pytest.mark.django_db
def test_enrollment_is_separate_from_login(settings, edge):
    api = client()
    path = "/api/v1/auth/register/"
    data = {"username": "pilot", "password": "qa-only-fixture-145!"}
    settings.REGISTRATION_NETWORKS = ()
    response = api.post(path, data, format="json", **edge)
    assert response.status_code == 403 and response.json()["code"] == "registration_closed"
    assert not User.objects.exists()
    settings.REGISTRATION_NETWORKS = (ip_network("192.0.2.0/24"),)
    assert api.post(path, data, format="json", **edge).status_code == 201
    settings.REGISTRATION_NETWORKS = ()
    assert api.post("/api/v1/auth/login/", data, format="json", **edge).status_code == 200


def test_service_error_logs_exclude_request_and_exception_data():
    import json
    import logging
    import sys

    from common.logging import SafeErrorFormatter

    try:
        raise ValueError("do-not-log-this-token")
    except ValueError:
        record = logging.LogRecord(
            "django.request", logging.ERROR, "", 0, "unsafe path", (), sys.exc_info()
        )
    data = json.loads(SafeErrorFormatter().format(record))
    assert data == {
        "environment": "dev",
        "event": "django.request",
        "level": "ERROR",
        "status": None,
        "request_id": None,
        "exception": "ValueError",
    }


def test_no_implicit_deployment(production, monkeypatch):
    monkeypatch.delenv("CRACK_ENV")
    with pytest.raises(ImproperlyConfigured, match="CRACK_ENV"):
        production()


@pytest.mark.parametrize(
    "field", ["DJANGO_SECRET_KEY", "DATABASE_URL", "REDIS_URL", "CHANNEL_PREFIX"]
)
def test_dev_rejects_production_settings(production, monkeypatch, field):
    import os

    retained = os.environ[field]
    for key, value in {
        "CRACK_ENV": "dev",
        "DJANGO_DEBUG": "1",
        "DJANGO_SECRET_KEY": "local",
        "DJANGO_ALLOWED_HOSTS": "localhost",
        "TRUST_TLS_PROXY": "0",
        "TRUSTED_PROXY_CIDRS": "",
        "DATABASE_URL": "postgresql://crack:pass@db/crack",
        "REDIS_URL": "redis://redis/0",
        "CHANNEL_PREFIX": "crack_dev",
    }.items():
        monkeypatch.setenv(key, value)
    assert production()["CRACK_ENV"] == "dev"
    monkeypatch.setenv(field, retained)
    with pytest.raises(ImproperlyConfigured):
        production()


def test_mobile_environment_tag():
    api = client()
    denied = api.post("/api/v1/auth/register/", {}, HTTP_X_CRACK_ENVIRONMENT="prod")
    assert denied.status_code == 403
    assert denied.json()["code"] == "environment_mismatch"
    for headers in [{}, {"HTTP_X_CRACK_ENVIRONMENT": "dev"}]:
        result = api.get("/api/v1/me/", **headers)
        assert result.status_code == 401
        assert result["X-Crack-Environment"] == "dev"
