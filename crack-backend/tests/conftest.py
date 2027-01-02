from copy import deepcopy
from uuid import uuid4

import pytest
from django.conf import settings as django_settings
from django.core.cache import cache
from rest_framework.test import APIClient

from accounts.models import User
from accounts.services import issue

if django_settings.CRACK_ENV != "dev":
    raise pytest.UsageError("Run the backend suite only in DEV.")


@pytest.fixture(autouse=True)
def isolate(settings):
    cache.clear()
    settings.SECURE_SSL_REDIRECT = False
    layers = deepcopy(settings.CHANNEL_LAYERS)
    layers["default"]["CONFIG"]["prefix"] = f"crack-test-{uuid4().hex}"
    settings.CHANNEL_LAYERS = layers
    settings.PASSWORD_HASHERS = ["django.contrib.auth.hashers.MD5PasswordHasher"]
    settings.ALLOWED_HOSTS = ["localhost", "testserver", "127.0.0.1"]


@pytest.fixture
def people():
    return [User.objects.create_user(username=name) for name in ("alex", "james", "sarah")]


def client(user=None):
    obj = APIClient()
    if user:
        obj.credentials(HTTP_AUTHORIZATION="Bearer " + issue(user)["access"])
    return obj


def post(api, path, body=None, key=None, status=201):
    result = api.post(
        "/api/v1/" + path, body or {}, format="json", HTTP_IDEMPOTENCY_KEY=str(key or uuid4())
    )
    assert result.status_code == status, (path, result.status_code, result.content[:500])
    return result.data


@pytest.fixture
def members(people):
    return [client(p) for p in people]
