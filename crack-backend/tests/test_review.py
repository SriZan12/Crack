"""Regressions from the Phase 04 backend review. All accounts are fixture data."""

import asyncio
from contextlib import suppress
from ipaddress import ip_network
from unittest.mock import patch
from uuid import uuid4

import pytest
from channels.db import database_sync_to_async as db
from channels.layers import get_channel_layer
from channels.testing import WebsocketCommunicator
from django.contrib.auth.forms import AdminPasswordChangeForm
from django.db import transaction
from rest_framework.exceptions import AuthenticationFailed

from accounts import services as identities
from accounts.models import User
from conversations import services
from conversations.consumer import ThreadConsumer
from safety.models import Hide
from safety.views import record

from .conftest import client, post

API = "/api/v1/"
pytestmark = pytest.mark.django_db


@pytest.mark.parametrize("method", ["partial", "admin", "disable_password"])
def test_password_reset_and_device_credential_lifetime(method):
    anon = client()
    tokens = post(
        anon, "auth/register/", {"username": "rose", "password": "Original long secret 97!"}
    )
    user = User.objects.get(username="rose")
    password = "Updated long secret 47!"
    if method == "partial":
        user.set_password(password)
        user.save(update_fields=["password"])
    else:
        data = (
            {"usable_password": "false"}
            if method == "disable_password"
            else {"usable_password": "true", "password1": password, "password2": password}
        )
        form = AdminPasswordChangeForm(user, data=data)
        assert form.is_valid(), form.errors
        form.save()
        assert user.has_usable_password() == (method == "admin")
    anon.credentials(HTTP_AUTHORIZATION="Bearer " + tokens["access"])
    assert anon.get(API + "me/").status_code == 401
    post(client(), "auth/refresh/", {"refresh": tokens["refresh"]}, status=401)
    post(
        client(),
        "auth/recover/",
        {"recovery_code": tokens["recovery_code"], "password": "Third secret 552!"},
        status=401,
    )


def test_reactivation_does_not_restore_devices(people):
    member = people[0]
    api = client(member)
    User.objects.filter(pk=member.id).update(is_active=False)
    assert api.get(API + "me/").status_code == 401
    User.objects.filter(pk=member.id).update(is_active=True)
    assert api.get(API + "me/").status_code == 401


def test_password_rollback_keeps_session(people):
    user = people[0]
    api = client(user)
    with transaction.atomic():
        user.set_password("Temporary during rollback")
        user.save()
        transaction.set_rollback(True)
    assert api.get(API + "me/").status_code == 200


@pytest.mark.parametrize("cmd", ["create", "edit", "hide", "end"])
def test_inflight_member_deactivation(people, cmd):
    user = people[0]
    root = services.create(user, uuid4(), "Open")[0]
    User.objects.filter(pk=user.pk).update(is_active=False)
    with pytest.raises(AuthenticationFailed):
        if cmd == "create":
            services.create(user, uuid4(), "Oops")
        elif cmd == "edit":
            identities.edit_profile(user, {"username": "updated"})
        elif cmd == "hide":
            record(user, Hide, {"crack_id": root.pk})
        else:
            services.end(user, root.pk)


def test_mobile_body_type(members):
    post(members[0], "cracks/", {"body": 128}, status=400)
    post(members[0], "reports/", {"reason": 37, "dish_id": 1}, status=400)


def test_socket_scheme_in_tls_mode(settings):
    settings.SECURE_SSL_REDIRECT = True
    settings.SECURE_PROXY_SSL_HEADER = None
    assert not ThreadConsumer.secure_transport({"scheme": "ws"}, {})
    assert ThreadConsumer.secure_transport({"scheme": "wss"}, {})
    proxy = {b"x-forwarded-proto": b"https"}
    assert not ThreadConsumer.secure_transport({"scheme": "ws"}, proxy)
    settings.SECURE_PROXY_SSL_HEADER = ("HTTP_X_FORWARDED_PROTO", "https")
    settings.TRUSTED_PROXIES = (ip_network("10.0.0.8"),)
    assert not ThreadConsumer.secure_transport({"scheme": "ws"}, proxy)
    scope = {"scheme": "ws", "client": ("10.0.0.8", 5000)}
    proxy[b"x-forwarded-for"] = b"192.0.2.10"
    assert ThreadConsumer.secure_transport(scope, proxy)
    proxy[b"x-forwarded-proto"] = b"http"
    assert not ThreadConsumer.secure_transport(scope, proxy)


@pytest.mark.django_db(transaction=True)
async def test_cancelled_consumer_releases_timer_and_group(people):
    root, _ = await db(services.create)(people[0], uuid4(), "open")
    token = (await db(identities.issue)(people[1]))["access"]
    consumer = ThreadConsumer()
    ws = WebsocketCommunicator(
        consumer,
        f"/ws/v1/cracks/{root.pk}/?after=1",
        headers=[(b"host", b"localhost"), (b"authorization", b"Bearer " + token.encode())],
    )
    ws.scope["url_route"] = {"kwargs": {"pk": root.pk}}
    layer = get_channel_layer()
    with patch.object(layer, "group_discard", wraps=layer.group_discard) as discard:
        assert (await ws.connect())[0]
        assert (await ws.receive_json_from())["type"] == "ready"
        await asyncio.sleep(0)
        timer = consumer.timer
        assert timer is not None
        ws.future.cancel()
        with suppress(asyncio.CancelledError):
            await ws.future
        try:
            assert timer.done()
            discard.assert_awaited_once_with(services.group(root.pk), consumer.channel_name)
        finally:
            if not timer.done():
                await consumer.cleanup()


def test_json_ids_and_field_errors(members):
    a, b, _ = members
    root = post(a, "cracks/", {"body": "ok"})
    for value in (str(root["id"]), float(root["id"]), True):
        problem = post(b, "hidden/", {"crack_id": value}, status=400)
        assert "crack_id" in problem["fields"]
    problem = post(a, "cracks/", {"detail": "unknown", "body": "hi"}, status=400)
    assert problem["code"] == "invalid" and "detail" in problem["fields"]
    post(b, f"cracks/{root['id']}/dishes/", {"parent_id": None, "body": "hi"})


def test_recovery_survives_hash_upgrade(settings):
    original = identities.set_credentials(username="maya", password="One secret 2345!")
    settings.PASSWORD_HASHERS = [
        "django.contrib.auth.hashers.PBKDF2PasswordHasher",
        "django.contrib.auth.hashers.MD5PasswordHasher",
    ]
    upgraded = identities.login("maya", "One secret 2345!")
    assert upgraded["user"].password.startswith("pbkdf2_sha256$")
    replaced = identities.set_credentials("Replacement secret 78!", original["recovery_code"])
    assert replaced["recovery_code"] != original["recovery_code"]
    assert (
        identities.set_credentials("Third secret 43!", replaced["recovery_code"])["user"]
        == original["user"]
    )


def test_password_change_stops_inflight_replies(people):
    a, b, _ = people
    root = services.create(a, uuid4(), "open")[0]
    updated = User.objects.get(pk=b.pk)
    updated.set_password("New secret for the user 890!")
    updated.save()
    with pytest.raises(AuthenticationFailed):
        services.answer(b, root.pk, uuid4(), "too late")
    assert not root.dishes.exists()


@pytest.mark.django_db(transaction=True)
def test_slow_notification_leaves_replay_intact(people):
    async def stalled(*args):
        await asyncio.sleep(5)

    with patch.object(services, "notify"):
        root = services.create(people[0], uuid4(), "open")[0]
    with (
        patch.object(get_channel_layer(), "group_send", stalled),
        patch.object(services.log, "warning") as logged,
    ):
        dish, created = services.answer(people[1], root.pk, uuid4(), "new")
    assert created
    logged.assert_called_once()
    response = client(people[0]).get(API + f"cracks/{root.pk}/events/?after=1")
    assert response.data["results"][0]["dish_id"] == dish.pk


def test_kotlin_schema_matches_http_contract():
    from drf_spectacular.generators import SchemaGenerator

    schema = SchemaGenerator().get_schema(public=True)
    models = schema["components"]["schemas"]
    for name in ("Profile", "Line", "Root"):
        assert set(models[name]["required"]) == set(models[name]["properties"])
    for feature in ("revision", "next_after"):
        assert models["ChangePage"]["properties"][feature]["format"] == "int64"
    assert models["Change"]["properties"]["position"]["format"] == "int64"
    assert models["ReplyRequest"]["additionalProperties"] is False
    assert models["PatchedUpdateRequest"]["minProperties"] == 1


def test_stale_hash_upgrade_cannot_undo_password_reset(settings):
    original = identities.set_credentials(username="elio", password="Initial secret 765!")
    in_flight = User.objects.get(pk=original["user"].pk)
    replacement = identities.set_credentials("Second secret 984!", original["recovery_code"])
    settings.PASSWORD_HASHERS = [
        "django.contrib.auth.hashers.PBKDF2PasswordHasher",
        "django.contrib.auth.hashers.MD5PasswordHasher",
    ]
    accepted = in_flight.check_password("Initial secret 765!")
    current = User.objects.get(pk=in_flight.pk)
    assert current.password == replacement["user"].password
    assert current.devices.count() == 1
    assert not accepted
