from datetime import timedelta
from uuid import uuid4

import pytest
from django.utils import timezone

from accounts.models import DeviceSession
from conversations import queries
from conversations.models import Dish
from safety.models import Report

from .conftest import client, post

pytestmark = pytest.mark.django_db
P = "/api/v1/"
PW = "a Test string! 95822"


def bearer(token):
    api = client()
    api.credentials(HTTP_AUTHORIZATION="Bearer " + token)
    return api


def get(api, path, status=200):
    res = api.get(P + path)
    assert res.status_code == status, (res.status_code, res.content[:250])
    return res.json()


def test_identity_rotation_recovery_logout():
    anon = client()
    get(anon, "me/", 401)
    data = {"username": "@Nina", "avatar": "heart", "password": PW}
    signup = post(anon, "auth/register/", data)
    assert signup["user"]["username"] == "nina"
    assert set(signup["user"]) == {"username", "avatar", "id"}
    assert DeviceSession.objects.get().access_hash != signup["access"]
    post(anon, "auth/register/", dict(data, username="Ｎｉｎａ"), status=409)
    post(anon, "auth/login/", dict(username="nina", password="incorrect passphrase"), status=401)
    token = post(anon, "auth/login/", dict(username="nina", password=PW), status=200)
    old = bearer(token["access"])
    fresh = post(anon, "auth/refresh/", {"refresh": token["refresh"]}, status=200)
    get(old, "me/", 401)
    post(anon, "auth/refresh/", {"refresh": token["refresh"]}, status=401)
    api = bearer(fresh["access"])
    assert get(api, "me/") == signup["user"]
    assert api.patch(P + "me/", {"avatar": "sky"}, format="json").data["avatar"] == "sky"
    recover = {"recovery_code": signup["recovery_code"], "password": "Stronger pass #27275!"}
    new = post(anon, "auth/recover/", recover, status=200)
    assert new["recovery_code"] != signup["recovery_code"]
    post(anon, "auth/recover/", recover, status=401)
    for access in (fresh["access"], signup["access"]):
        get(bearer(access), "me/", 401)
    post(anon, "auth/refresh/", {"refresh": fresh["refresh"]}, status=401)
    current = bearer(new["access"])
    post(current, "auth/logout/", status=204)
    get(current, "me/", 401)


@pytest.mark.parametrize(
    "change",
    [
        {"avatar": "bogus"},
        {"username": "x" * 17},
        {"username": "?bad"},
        {"password": "123"},
        {"is_staff": True},
    ],
)
def test_invalid_registration(change):
    post(client(), "auth/register/", {"username": "good", "password": PW, **change}, status=400)


def test_expiration(members):
    DeviceSession.objects.update(access_until=timezone.now() - timedelta(seconds=1))
    get(members[0], "me/", 401)


def test_profile_permissions(members):
    a, b, _ = members
    assert a.patch(P + "me/", {"username": "James"}, format="json").status_code == 409
    assert a.patch(P + "me/", {"is_superuser": True}, format="json").status_code == 400
    obj = a.patch(P + "me/", {"username": "New_name"}, format="json").data
    assert get(b, f"users/{obj['id']}/")["username"] == "new_name"
    get(b, "cracks/9223372036854775808/", 404)


def test_validation_and_throttle(members):
    a, *_ = members
    assert a.post(P + "cracks/", {"body": "hey"}, format="json").status_code == 400
    for payload in [
        {"body": ""},
        {"body": " "},
        {"body": "x" * 501},
        {"body": "ok", "author_id": 5},
    ]:
        post(a, "cracks/", payload, status=400)
    for _ in range(26):
        last = a.post(P + "cracks/", {}, format="json")
    assert last.status_code == 429
    assert last.data["code"] == "throttled"


def test_full_conversation(members):
    a, b, c = members
    key = uuid4()
    content = {"body": "My cooking brings the whole building together."}
    root = post(a, "cracks/", content, key)
    assert post(a, "cracks/", content, key, 200) == root
    post(a, "cracks/", {"body": "Changed"}, key, 409)
    root_id = root["id"]
    path = f"cracks/{root_id}/"
    dishes = path + "dishes/"
    assert get(b, "discover/")["results"] == [root]
    post(a, dishes, {"body": "self"}, status=403)
    k = uuid4()
    first = {"body": "In the parking lot."}
    james = post(b, dishes, first, k)
    sarah = post(c, dishes, {"body": "On a fire truck."})
    alex = post(a, dishes, {"body": "You brought a plate.", "parent_id": james["id"]})
    child = post(b, dishes, {"body": "Evidence.", "parent_id": alex["id"]})
    sister = post(c, dishes, {"body": "I met the neighbors.", "parent_id": james["id"]})
    post(c, path + "end/", status=403)
    done = post(a, path + "end/", status=200)
    assert done["ended_at"] and done["direct_count"] == 2 and done["total_count"] == 5
    assert post(a, path + "end/", status=200) == done
    for actor in members:
        post(actor, dishes, {"body": "Late", "parent_id": james["id"]}, status=409)
        assert get(actor, path) == done
        assert get(actor, "discover/")["results"] == []
    assert post(b, dishes, first, k, 200)["id"] == james["id"]
    assert get(a, "me/cracks/?status=ended")["results"] == [done]
    assert get(b, "me/cracks/?status=ended")["results"] == []
    roots = get(a, dishes + "?limit=1")
    assert roots["results"][0]["id"] == sarah["id"]
    assert get(a, dishes + f"?before={roots['next_before']}")["results"][0]["child_count"] == 2
    assert [d["id"] for d in get(a, f"dishes/{james['id']}/replies/")["results"]] == [
        sister["id"],
        alex["id"],
    ]
    assert get(a, f"dishes/{child['id']}/")["parent_id"] == alex["id"]
    one = get(a, path + "events/?limit=3")
    two = get(a, path + f"events/?after={one['next_after']}")
    all_events = one["results"] + two["results"]
    assert [e["type"] for e in all_events] == ["crack.created"] + ["dish.created"] * 5 + [
        "crack.ended"
    ]
    assert [e["position"] for e in all_events] == list(range(1, 8))
    assert get(a, path + "events/?after=7")["results"] == []
    get(a, path + "events/?after=8", 400)


def test_visibility_and_reporting(members):
    a, b, c = members
    pk = post(a, "cracks/", {"body": "Hi"})["id"]
    path = f"cracks/{pk}/"
    line = post(b, path + "dishes/", {"body": "Hi back."})
    dish = {"dish_id": line["id"]}
    target = {"crack_id": pk}
    post(a, "hidden/", target, status=403)
    post(c, "hidden/", {**dish, **target}, status=400)
    post(c, "reports/", {**dish, "reason": "Review"})
    post(c, "reports/", {**dish, "reason": "Again"}, status=200)
    assert Report.objects.count() == 1
    rec = post(c, "hidden/", dish)
    assert post(c, "hidden/", dish, status=200) == rec
    detail = f"dishes/{line['id']}/"
    assert get(c, detail)["body"] is None and get(a, detail)["body"] == "Hi back."
    post(c, path + "dishes/", {"parent_id": line["id"], "body": "Hey"}, status=403)
    hidden = f"hidden/{rec['id']}/"
    assert a.delete(P + hidden).status_code == 404
    assert c.delete(P + hidden).status_code == 204
    assert get(c, detail)["hidden"] is False
    rec = post(c, "hidden/", target)
    for url in (path, detail, path + "events/", path + "dishes/"):
        get(c, url, 404)
    assert get(c, "discover/")["results"] == []
    assert get(c, "hidden/")["results"] == [rec]
    assert get(b, "discover/")["results"][0]["id"] == pk
    post(c, path + "dishes/", {"body": "Late"}, status=404)


def test_discovery_and_cursor(members, monkeypatch):
    a, b, _ = members
    ids = [post(a, "cracks/", {"body": f"Test {i}"})["id"] for i in range(5)]
    monkeypatch.setattr(queries.random, "random", lambda: 0.9999999)
    got = get(b, "discover/?limit=10&exclude=" + str(ids[1]) + "&exclude=" + str(ids[2]))
    assert {x["id"] for x in got["results"]} == set(ids) - {ids[1], ids[2]}
    get(b, "discover/?limit=51", 400)
    get(b, "cracks/?before=0", 400)
    get(b, "cracks/?status=gone", 400)
    get(b, "cracks/?bad=1", 400)
    assert len(get(b, "cracks/?limit=3")["results"]) == 3


def test_wrong_parent(members):
    a, b, _ = members
    p, q = [post(a, "cracks/", {"body": t})["id"] for t in ["A", "B"]]
    x = post(b, f"cracks/{p}/dishes/", {"body": "Ok"})
    post(b, f"cracks/{q}/dishes/", {"body": "oops", "parent_id": x["id"]}, status=400)
    assert Dish.objects.count() == 1


def test_limits_and_idempotency_scope(members):
    a, b, _ = members
    huge = a.post(P + "cracks/", {"body": "A" * 66000}, format="json")
    assert huge.status_code == 413
    key = uuid4()
    root = post(a, "cracks/", {"body": "test"}, key)
    other = post(b, "cracks/", {"body": "test"}, key)
    assert root["id"] != other["id"]
    path = f"cracks/{root['id']}/dishes/"
    post(b, path, {"body": "hi"}, key)
    post(b, path, {"body": "changed"}, key, 409)


def test_home_previews_respect_visibility_paging_and_reply_depth(
    members, people, django_assert_num_queries
):
    a, b, reader = members
    roots = [post(a, "cracks/", {"body": str(i)})["id"] for i in range(6)]
    for pk in roots:
        post(b, f"cracks/{pk}/dishes/", {"body": f"Visible {pk}"})
    pk = roots[-1]
    path = f"cracks/{pk}/dishes/"
    newer = post(b, path, {"body": "Hidden from reader"})
    post(a, path, {"body": "Nested", "parent_id": newer["id"]})
    post(reader, "hidden/", {"dish_id": newer["id"]})
    post(reader, "hidden/", {"crack_id": roots[0]})

    with django_assert_num_queries(1):
        rows = list(queries.previews(people[2], roots))
        assert all(row.author.username == "james" for row in rows)
    assert {row.body for row in rows} == {f"Visible {i}" for i in roots[1:]}
    sample = get(reader, "discover/?limit=10")
    assert {d["crack_id"] for d in sample["previews"]} == set(roots[1:])
    page = get(reader, "cracks/?status=all&limit=1")
    assert [d["body"] for d in page["previews"]] == [f"Visible {pk}"]
    assert get(a, "cracks/?limit=1")["previews"][0]["id"] == newer["id"]
    post(reader, "hidden/", {"dish_id": page["previews"][0]["id"]})
    assert get(reader, "cracks/?limit=1")["previews"] == []
    post(a, f"cracks/{pk}/end/", status=200)
    assert get(b, "cracks/?status=ended")["previews"][0]["id"] == newer["id"]


def test_seed_is_repeatable(settings):
    from django.core.management import call_command
    from django.core.management.base import CommandError

    from conversations.models import Crack

    settings.DEBUG = False
    with pytest.raises(CommandError):
        call_command("seed_demo")
    settings.DEBUG = True
    call_command("seed_demo")
    call_command("seed_demo")
    assert Crack.objects.filter(ended_at=None).count() == 8 and Dish.objects.count() == 11
