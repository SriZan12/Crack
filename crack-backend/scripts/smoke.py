"""Exercise the running local Compose stack. Writes three test accounts and an ended Crack."""

import json
import os
import secrets
from contextlib import ExitStack
from uuid import uuid4

import httpx
from websockets.sync.client import connect

PORT = int(os.getenv("API_PORT", "8000"))
BASE = f"http://127.0.0.1:{PORT}"


def run():
    with ExitStack() as stack:
        api = stack.enter_context(
            httpx.Client(
                base_url=BASE + "/api/v1/",
                timeout=15,
                trust_env=False,
                headers={"X-Crack-Environment": "dev"},
            )
        )
        for url in ["/health/ready/", "/api/schema/", "/api/docs/"]:
            resp = api.get(BASE + url)
            assert resp.status_code == 200, (url, resp.status_code)
            if url == "/health/ready/" and resp.headers.get("X-Crack-Environment") != "dev":
                raise RuntimeError("Smoke accounts require a local DEV backend.")
        suffix = uuid4().hex[:8]

        def user(name, avatar):
            data = {
                "username": name + suffix,
                "password": secrets.token_urlsafe(24),
                "avatar": avatar,
            }
            r = api.post("auth/register/", json=data)
            assert r.status_code == 201, r.status_code
            return {"Authorization": "Bearer " + r.json()["access"]}

        a, b, c = user("alex", "lime"), user("james", "peach"), user("sarah", "lilac")

        def write(headers, path, payload, expected=201):
            response = api.post(
                path, json=payload, headers={**headers, "Idempotency-Key": str(uuid4())}
            )
            assert response.status_code == expected, (path, response.status_code)
            return response.json()

        def read(headers, path):
            response = api.get(path, headers=headers)
            assert response.status_code == 200, (path, response.status_code)
            return response.json()

        root = write(a, "cracks/", {"body": "My cooking brings the whole building together."})
        pk = root["id"]
        path = f"cracks/{pk}/"
        assert pk in [r["id"] for r in read(b, "discover/?limit=50")["results"]]
        sockets = []
        for h in (a, b, c):
            ws = stack.enter_context(
                connect(
                    f"ws://127.0.0.1:{PORT}/ws/v1/cracks/{pk}/?after=0",
                    additional_headers={**h, "X-Crack-Environment": "dev"},
                    proxy=None,
                    open_timeout=8,
                    close_timeout=2,
                )
            )
            assert json.loads(ws.recv(timeout=5))["type"] == "ready"
            sockets.append(ws)

        def check_event(pos, kind):
            for ws in sockets:
                event = json.loads(ws.recv(timeout=6))
                assert (event["type"], event["crack_id"], event["position"]) == (kind, pk, pos), (
                    event
                )

        check_event(1, "crack.created")

        def dish(who, body, pos, parent_id=None):
            obj = write(who, path + "dishes/", {"body": body, "parent_id": parent_id})
            check_event(pos, "dish.created")
            return obj["id"]

        first = dish(b, "In pajamas, in the parking lot.", 2)
        dish(c, "Your regulars arrive in a fire truck.", 3)
        answer = dish(a, "You still came down with a plate.", 4, first)
        dish(b, "Someone had to collect evidence.", 5, answer)
        dish(c, "I came to meet the neighbors.", 6, first)
        write(b, path + "end/", {}, 403)
        closed = write(a, path + "end/", {}, 200)
        check_event(7, "crack.ended")
        assert closed["total_count"] == 5 and closed["direct_count"] == 2
        assert (
            write(b, path + "dishes/", {"body": "late", "parent_id": first}, 409)["code"]
            == "crack_ended"
        )
        for h in [a, b, c]:
            assert read(h, path) == closed
            assert len(read(h, path + "events/")["results"]) == 7
            assert len(read(h, f"dishes/{first}/replies/")["results"]) == 2
            assert pk not in [r["id"] for r in read(h, "discover/?limit=50")["results"]]
        assert read(a, "me/cracks/?status=ended")["results"] == [closed]
        for h in (a, b, c):
            assert api.post("auth/logout/", headers=h).status_code == 204
        print(
            "PASS: three users, three live sockets, seven ordered events each, read-only history."
        )


if __name__ == "__main__":
    run()
