"""Exercise only this checkout's local TLS endpoint. Leaves an ended synthetic thread."""

import json
import os
import secrets
import ssl
from contextlib import ExitStack
from pathlib import Path
from uuid import uuid4

import httpx
from websockets.sync.client import connect

HOST = f"127.0.0.1:{int(os.environ.get('CRACK_QA_PORT', '18443'))}"
CA = Path(__file__).resolve().parent / ".state/res/raw/crack_stage_ca.pem"


def main():
    if not __debug__:
        raise RuntimeError("Run with Python assertions enabled")
    tls = ssl.create_default_context(cafile=CA)
    with ExitStack() as stack:
        client = stack.enter_context(
            httpx.Client(
                base_url=f"https://{HOST}",
                timeout=25,
                verify=tls,
                trust_env=False,
                headers={"X-Crack-Environment": "qa"},
            )
        )
        for name in ("live", "ready"):
            response = client.get(f"/health/{name}/")
            if response.headers.get("X-Crack-Environment") != "qa":
                raise RuntimeError("Use the private QA stack before creating test accounts.")
            assert response.json() == {name: True}
            assert "max-age=" in response.headers["strict-transport-security"]
        for path in ("/admin/", "/api/docs/", "/api/schema/"):
            assert client.get(path).status_code == 404
        assert client.get("/api/v1/me/").status_code == 401
        over = client.post("/api/v1/cracks/", content=b"a" * 65537)
        assert over.status_code == 413 and over.json()["code"] == "too_large"
        assert client.get("/health/live/", headers={"Host": "wrong.test"}).status_code == 421
        # These untrusted values must be replaced by the edge.
        assert (
            client.get(
                "/health/live/",
                headers={"X-Forwarded-Proto": "http", "X-Forwarded-For": "invalid, list"},
            ).status_code
            == 200
        )
        print(
            "PASS  Verified TLS, HSTS, health, anonymous access denial, private routes, body limit"
        )

        def request(method, path, status=200, member=None, *, data=None, key=None):
            headers = {}
            if member:
                headers["Authorization"] = member
            if key:
                headers["Idempotency-Key"] = key
            result = client.request(method, "/api/v1/" + path, headers=headers, json=data)
            assert result.status_code == status, (path, result.status_code)
            assert "no-store" in result.headers["cache-control"]
            return result.json() if result.content else None

        codes = {}

        def member(avatar):
            response = request(
                "POST",
                "auth/register/",
                201,
                data={
                    "username": "stage" + uuid4().hex[:8],
                    "password": secrets.token_urlsafe(24),
                    "avatar": avatar,
                },
            )
            bearer = "Bearer " + response["access"]
            codes[bearer] = response["recovery_code"]
            return bearer

        owner, guest, reader = map(member, ("lime", "lilac", "peach"))
        root = request(
            "POST",
            "cracks/",
            201,
            owner,
            data={"body": "My alarm snoozes me."},
            key=str(uuid4()),
        )
        path = f"cracks/{root['id']}/"

        def watch(member, cursor):
            sock = stack.enter_context(
                connect(
                    f"wss://{HOST}/ws/v1/{path}?after={cursor}",
                    additional_headers={"Authorization": member, "X-Crack-Environment": "qa"},
                    ssl=tls,
                    proxy=None,
                    open_timeout=25,
                    close_timeout=3,
                )
            )
            ready = json.loads(sock.recv(timeout=25))
            assert ready["type"] == "ready" and ready["crack_id"] == root["id"]
            return sock

        def event(sock, position, kind):
            item = json.loads(sock.recv(timeout=25))
            assert (item["position"], item["type"], item["crack_id"]) == (
                position,
                kind,
                root["id"],
            )

        live = watch(owner, 0)
        resumed = watch(reader, 0)
        key = str(uuid4())
        data = {"body": "It asked for five more minutes."}
        direct = request("POST", path + "dishes/", 201, guest, data=data, key=key)
        retry = request("POST", path + "dishes/", 200, guest, data=data, key=key)
        assert direct["id"] == retry["id"]
        for sock in (live, resumed):
            event(sock, 1, "crack.created")
            event(sock, 2, "dish.created")
        resumed.close()
        for author, text in (
            (owner, "We are negotiating."),
            (guest, "With a blanket clause?"),
        ):
            request(
                "POST",
                path + "dishes/",
                201,
                author,
                key=str(uuid4()),
                data={"body": text, "parent_id": direct["id"]},
            )
        request("POST", path + "end/", 403, guest)
        done = request("POST", path + "end/", 200, owner)
        assert done["total_count"] == 3 and done["direct_count"] == 1 and done["ended_at"]
        for sock in (live, watch(reader, 2)):
            event(sock, 3, "dish.created")
            event(sock, 4, "dish.created")
            event(sock, 5, "crack.ended")
        print("PASS  Live WSS and reconnect from position 2 with two sibling replies and closure")
        late = request("POST", path + "dishes/", 409, guest, data=data, key=str(uuid4()))
        assert late["code"] == "crack_ended"
        assert request("GET", path, 200, reader) == done
        assert len(request("GET", f"dishes/{direct['id']}/replies/", 200, reader)["results"]) == 2
        request("PATCH", "me/", 200, reader, data={"avatar": "sky"})
        request("POST", "reports/", 201, reader, data={"dish_id": direct["id"], "reason": "QA"})
        hide = request("POST", "hidden/", 201, reader, data={"dish_id": direct["id"]})
        request("DELETE", f"hidden/{hide['id']}/", 204, reader)
        rotated = request(
            "POST",
            "auth/recover/",
            data={"recovery_code": codes[reader], "password": secrets.token_urlsafe(24)},
        )
        request("GET", "me/", 401, reader)
        reader = "Bearer " + rotated["access"]
        print("PASS  Profile, report, hide, restore and credential revocation under runtime grants")
        for who in (guest, reader, owner):
            request("POST", "auth/logout/", 204, who)
        print(
            "PASS  Retry identity, owner-only closure, late write rejection, readable history, logout"
        )


if __name__ == "__main__":
    main()
