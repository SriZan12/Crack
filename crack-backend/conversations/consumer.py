import asyncio
import logging
from contextlib import suppress
from urllib.parse import parse_qs

from channels.db import database_sync_to_async
from channels.generic.websocket import AsyncJsonWebsocketConsumer
from django.conf import settings
from django.http.request import split_domain_port, validate_host
from redis.exceptions import RedisError

from accounts.authentication import authenticate_header_bytes
from common.api import MAX_ID
from common.proxy import client_address

from .queries import events, roots
from .services import group

log = logging.getLogger("crack")
MAX_REPLAY = 100


class ThreadConsumer(AsyncJsonWebsocketConsumer):
    """Notifications wake the reader. PostgreSQL supplies order and durable replay."""

    timer = None
    room = None
    stopped = False

    async def __call__(self, scope, receive, send):
        # An ASGI cancellation or layer failure can skip websocket.disconnect.
        try:
            await super().__call__(scope, receive, send)
        finally:
            await self.cleanup()

    @staticmethod
    def secure_transport(scope, headers):
        if settings.TRUSTED_PROXIES:
            peer = scope.get("client")
            try:
                client_address(
                    peer[0] if peer else None,
                    headers.get(b"x-forwarded-for", b"").decode("ascii"),
                    headers.get(b"x-forwarded-proto", b"").decode("ascii"),
                )
            except ValueError:
                return False
            return True
        return not settings.SECURE_SSL_REDIRECT or scope.get("scheme") == "wss"

    @database_sync_to_async
    def read(self, *, validate_only=False):
        device = authenticate_header_bytes(self.authorization)
        if device is None:
            return 4401, None
        root = roots(device.user).filter(pk=self.pk).first()
        if root is None:
            return 4404, None
        if self.cursor > root.revision:
            return 4400, None
        if validate_only:
            return None, None
        if root.revision - self.cursor > MAX_REPLAY:
            return None, {"revision": root.revision, "next_after": self.cursor}
        return None, events(root, self.cursor, MAX_REPLAY)

    async def connect(self):
        headers = {}
        for name, value in self.scope["headers"]:
            if name in headers and name in {
                b"host",
                b"authorization",
                b"x-forwarded-for",
                b"x-forwarded-proto",
                b"x-crack-environment",
            }:
                return await self.close(code=4403)
            headers[name] = value
        host = split_domain_port(headers.get(b"host", b"").decode("latin1"))[0]
        if (
            not self.secure_transport(self.scope, headers)
            or (
                b"x-crack-environment" in headers
                and headers[b"x-crack-environment"] != settings.CRACK_ENV.encode()
            )
            or b"origin" in headers
            or not host
            or not validate_host(host, settings.ALLOWED_HOSTS)
        ):
            return await self.close(code=4403)
        self.pk = self.scope["url_route"]["kwargs"]["pk"]
        self.authorization = headers.get(b"authorization", b"")
        try:
            qs = parse_qs(
                self.scope["query_string"].decode("ascii"), strict_parsing=True, max_num_fields=1
            )
            self.cursor = int(qs.get("after", ["0"])[0])
            if set(qs) - {"after"} or not 0 <= self.cursor <= MAX_ID or not 0 < self.pk <= MAX_ID:
                raise ValueError
        except ValueError:
            return await self.close(code=4400)
        self.lock = asyncio.Lock()
        code, _ = await self.read(validate_only=True)
        if code:
            return await self.close(code=code)
        self.room = group(self.pk)
        await self.channel_layer.group_add(self.room, self.channel_name)
        await self.accept()
        await self.sync(first=True)
        if not self.stopped:
            self.timer = asyncio.create_task(self.periodic())

    async def sync(self, first=False):
        async with self.lock:
            if self.stopped:
                return
            code, batch = await self.read()
            if code:
                self.stopped = True
                return await self.close(code=code)
            if first:
                await self.send_json(
                    {"type": "ready", "crack_id": self.pk, "revision": batch["revision"]}
                )
            if batch["next_after"] is not None:
                self.stopped = True
                await self.send_json({"type": "sync_required", "after": self.cursor})
                return await self.close(code=4409)
            for change in batch["results"]:
                await self.send_json(change)
                self.cursor = change["position"]

    async def periodic(self):
        try:
            while not self.stopped:
                await asyncio.sleep(settings.SOCKET_RESYNC_SECONDS)
                await self.sync()
        except Exception:
            self.stopped = True
            await self.close(code=1011)

    async def conversation_changed(self, event):
        await self.sync()

    async def receive(self, text_data=None, bytes_data=None, **kwargs):
        self.stopped = True
        await self.close(code=4400)

    async def cleanup(self):
        self.stopped = True
        if self.timer:
            self.timer.cancel()
            with suppress(asyncio.CancelledError):
                await self.timer
        if self.room:
            try:
                async with asyncio.timeout(1):
                    await self.channel_layer.group_discard(self.room, self.channel_name)
            except (RedisError, OSError):
                log.warning('{"event":"group_discard_failed","crack_id":%d}', self.pk)
