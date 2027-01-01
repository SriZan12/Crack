from ipaddress import ip_network
from unittest.mock import patch
from uuid import uuid4

import pytest
from channels.db import database_sync_to_async as db
from channels.layers import get_channel_layer
from channels.testing import WebsocketCommunicator

from accounts.models import DeviceSession
from accounts.services import issue
from config.asgi import application
from conversations import services
from safety.models import Hide

pytestmark = pytest.mark.django_db(transaction=True)


def socket(root, token, cursor=0, extra=None):
    return WebsocketCommunicator(
        application,
        f"/ws/v1/cracks/{root.id}/?after={cursor}",
        headers=[
            (b"host", b"localhost"),
            (b"authorization", b"Bearer " + token.encode()),
            *(extra or []),
        ],
    )


@db
def setup(people):
    a, b, _ = people
    root = services.create(a, uuid4(), "root")[0]
    return root, issue(b)["access"]


async def test_replay_live_and_revocation(people, settings):
    settings.SOCKET_RESYNC_SECONDS = 0.25
    a, b, c = people
    root, token = await setup(people)
    invalid = socket(root, "bad")
    assert await invalid.connect() == (False, 4401)
    await invalid.disconnect()
    blocked = socket(root, token, extra=[(b"origin", b"https://example.com")])
    assert await blocked.connect() == (False, 4403)
    await blocked.disconnect()
    wrong = socket(root, token, extra=[(b"x-crack-environment", b"prod")])
    assert await wrong.connect() == (False, 4403)
    await wrong.disconnect()
    ws = socket(root, token, extra=[(b"x-crack-environment", b"dev")])
    assert (await ws.connect())[0]
    assert (await ws.receive_json_from())["type"] == "ready"
    assert (await ws.receive_json_from())["type"] == "crack.created"
    line, _ = await db(services.answer)(c, root.id, uuid4(), "hi")
    change = await ws.receive_json_from(timeout=3)
    assert change["dish_id"] == line.id and change["position"] == 2
    await get_channel_layer().group_send(services.group(root.pk), {"type": "conversation.changed"})
    assert await ws.receive_nothing(timeout=0.15)
    await ws.disconnect()
    await db(services.answer)(a, root.pk, uuid4(), "thanks", line.id)
    ws = socket(root, token, 2)
    assert (await ws.connect())[0]
    assert (await ws.receive_json_from())["revision"] == 3
    assert (await ws.receive_json_from())["position"] == 3
    with patch.object(services, "notify"):
        await db(services.end)(a, root.pk)
    assert (await ws.receive_json_from(timeout=4))["type"] == "crack.ended"
    await db(DeviceSession.objects.filter(user=b).delete)()
    assert (await ws.receive_output(timeout=4))["code"] == 4401
    await ws.disconnect()


async def test_hidden_thread_and_bad_cursor(people):
    root, token = await setup(people)
    for cursor in [-1, 2, "no"]:
        ws = socket(root, token, cursor)
        assert await ws.connect() == (False, 4400)
        await ws.disconnect()
    await db(Hide.objects.create)(user=people[1], crack=root)
    ws = socket(root, token)
    assert await ws.connect() == (False, 4404)
    await ws.disconnect()


async def test_backlog_requires_rest(people):
    root, token = await setup(people)

    @db
    def populate():
        from django.db import transaction

        with patch.object(services, "notify"), transaction.atomic():
            for _ in range(100):
                services.answer(people[1], root.id, uuid4(), "message")

    await populate()
    ws = socket(root, token)
    assert (await ws.connect(timeout=4))[0]
    assert (await ws.receive_json_from())["revision"] == 101
    assert (await ws.receive_json_from())["type"] == "sync_required"
    assert (await ws.receive_output())["code"] == 4409
    await ws.disconnect()


async def test_tls_required_for_native_socket(people, settings):
    root, token = await setup(people)
    settings.SECURE_SSL_REDIRECT = True
    settings.SECURE_PROXY_SSL_HEADER = None
    forwarded = [(b"x-forwarded-proto", b"https")]
    for extra in (None, forwarded):
        plain = socket(root, token, extra=extra)
        plain.scope["scheme"] = "ws"
        assert await plain.connect() == (False, 4403)
        await plain.disconnect()

    direct = socket(root, token)
    direct.scope["scheme"] = "wss"
    assert (await direct.connect())[0]
    await direct.disconnect()

    settings.SECURE_PROXY_SSL_HEADER = ("HTTP_X_FORWARDED_PROTO", "https")
    settings.TRUSTED_PROXIES = (ip_network("10.0.0.8"),)
    forwarded.append((b"x-forwarded-for", b"192.0.2.1"))
    for peer, headers in [
        ("10.0.0.9", forwarded),
        ("10.0.0.8", forwarded[:1]),
        ("10.0.0.8", forwarded + [forwarded[0]]),
        ("10.0.0.8", forwarded + [(b"authorization", b"duplicate")]),
    ]:
        rejected = socket(root, token, extra=headers)
        rejected.scope["client"] = (peer, 12345)
        assert await rejected.connect() == (False, 4403)
        await rejected.disconnect()

    proxy = socket(root, token, extra=forwarded)
    proxy.scope["client"] = ("10.0.0.8", 12345)
    proxy.scope["scheme"] = "ws"
    assert (await proxy.connect())[0]
    await proxy.disconnect()


async def test_reset_revokes_live_session(people, settings):
    settings.SOCKET_RESYNC_SECONDS = 0.15
    root, token = await setup(people)
    ws = socket(root, token, 1)
    assert (await ws.connect())[0]
    assert (await ws.receive_json_from())["type"] == "ready"
    people[1].set_password("Long random test password")
    await db(people[1].save)(update_fields=["password"])
    assert (await ws.receive_output(timeout=4))["code"] == 4401
    await ws.disconnect()
