from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
from time import monotonic, sleep
from unittest.mock import patch
from uuid import uuid4

import pytest
from django.db import IntegrityError, connection, connections, transaction
from django.test.utils import CaptureQueriesContext

from accounts.services import edit_profile
from common.api import Conflict
from conversations import services as svc
from conversations.models import Crack, Dish

from .conftest import client


@pytest.mark.django_db
def test_trigger_and_immutability(people):
    a, b, _ = people
    r, s = [svc.create(a, uuid4(), v)[0] for v in ["x", "y"]]
    line = svc.answer(b, r.pk, uuid4(), "test")[0]
    args = dict(author=b, body="X", request_id=uuid4(), position=2)
    for bad in [
        lambda: Dish.objects.create(crack=s, parent=line, **args),
        lambda: Dish.objects.create(crack=s, **dict(args, author=a)),
        lambda: Dish.objects.create(crack=s, **dict(args, position=5)),
        lambda: Dish.objects.filter(pk=line.pk).update(parent=line),
        lambda: Crack.objects.filter(pk=s.pk).update(author=b),
        lambda: Crack.objects.filter(pk=s.pk).update(total_count=4),
        lambda: Dish.objects.filter(pk=line.pk).delete(),
    ]:
        with pytest.raises(IntegrityError), transaction.atomic():
            bad()
    s.refresh_from_db()
    assert s.total_count == 0
    svc.end(a, s.pk)
    with pytest.raises(IntegrityError), transaction.atomic():
        Dish.objects.create(crack=s, **args)
    with pytest.raises(IntegrityError), transaction.atomic():
        Crack.objects.filter(pk=s.pk).update(ended_at=None)


@pytest.mark.django_db
def test_deep_branch_bounded_queries(people):
    a, b, _ = people
    root = svc.create(a, uuid4(), "many")[0]
    rows = []
    for i in range(55):
        rows.append(svc.answer(b, root.id, uuid4(), str(i))[0])
    head = rows[0]
    for _ in range(110):
        head = svc.answer(b, root.id, uuid4(), "nested", head.id)[0]
    api = client(a)
    with CaptureQueriesContext(connection) as q:
        result = api.get(f"/api/v1/cracks/{root.id}/dishes/?limit=50")
    assert len(q) == 3  # device + root + 51 lines (joined authors and correlated hides)
    assert len(result.data["results"]) == 50
    assert result.data["next_before"] == rows[5].pk
    root.refresh_from_db()
    assert (root.direct_count, root.total_count) == (55, 165)
    assert head.position == 166


@pytest.mark.django_db(transaction=True)
def test_rollback_is_silent_and_counts_recover(people):
    a, b, _ = people
    with patch.object(svc, "notify") as call:
        root = svc.create(a, uuid4(), "hello")[0]
        call.reset_mock()
        with pytest.raises(RuntimeError), transaction.atomic():
            svc.answer(b, root.id, uuid4(), "test")
            svc.end(a, root.id)
            assert not call.called
            raise RuntimeError
        assert not call.called
        root.refresh_from_db()
        assert root.revision == 1
        assert svc.answer(b, root.id, uuid4(), "again")[0].position == 2
        call.assert_called_once_with(root.pk)


def independent(fn):
    try:
        return fn()
    finally:
        connections.close_all()


def wait_for_lock(blocker):
    limit = monotonic() + 8
    with connection.cursor() as cursor:
        while monotonic() < limit:
            cursor.execute("SELECT pg_stat_clear_snapshot()")
            cursor.execute(
                "select exists(select 1 from pg_stat_activity where %s=any(pg_blocking_pids(pid)))",
                [blocker],
            )
            if cursor.fetchone()[0]:
                return
            sleep(0.01)
    raise AssertionError("The competing statement never waited for the transaction")


@pytest.mark.parametrize("close_first", [True, False])
@pytest.mark.django_db(transaction=True)
def test_close_linearizes_at_row_lock(people, close_first):
    a, b, _ = people

    def close():
        return svc.end(a, root.pk)

    def reply():
        return svc.answer(b, root.pk, uuid4(), "new")

    with patch.object(svc, "notify"), ThreadPoolExecutor(1) as pool:
        root = svc.create(a, uuid4(), "x")[0]
        with transaction.atomic():
            (close if close_first else reply)()
            future = pool.submit(independent, reply if close_first else close)
            wait_for_lock(connection.connection.info.backend_pid)
        if close_first:
            with pytest.raises(Conflict) as err:
                future.result(timeout=5)
            assert err.value.get_codes() == "crack_ended"
        else:
            future.result(timeout=5)
    root.refresh_from_db()
    assert root.ended_at
    assert root.total_count == root.dishes.count() == int(not close_first)


@pytest.mark.django_db(transaction=True)
def test_simultaneous_retries_and_siblings(people):
    a, b, c = people
    with patch.object(svc, "notify"), ThreadPoolExecutor(4) as pool:
        root = svc.create(a, uuid4(), "x")[0]
        gate = Barrier(4, timeout=8)

        def work(actor, key):
            gate.wait()
            return svc.answer(actor, root.pk, key, "dish")

        repeated = uuid4()
        futures = [
            pool.submit(independent, lambda u=u, k=k: work(u, k))
            for u, k in [(b, repeated), (b, repeated), (c, uuid4()), (b, uuid4())]
        ]
        items = [f.result(timeout=10) for f in futures]
        assert sum(new for _, new in items) == 3
        assert items[0][0].pk == items[1][0].pk
        assert sorted(root.dishes.values_list("position", flat=True)) == [2, 3, 4]
        root.refresh_from_db()
        assert root.direct_count == root.total_count == 3


@pytest.mark.django_db(transaction=True)
def test_concurrent_partial_profiles(people):
    user = people[0]
    gate = Barrier(2, timeout=5)

    def update(attrs):
        gate.wait()
        return edit_profile(user, attrs)

    with ThreadPoolExecutor(2) as pool:
        tasks = [
            pool.submit(independent, lambda a=a: update(a))
            for a in [{"avatar": "heart"}, {"username": "new"}]
        ]
        for task in tasks:
            task.result(timeout=8)
    user.refresh_from_db()
    assert user.username == "new" and user.avatar == "heart"


@pytest.mark.django_db
def test_large_flat_page_cost(people):
    a, b, _ = people
    root = svc.create(a, uuid4(), "large")[0]
    Dish.objects.bulk_create(
        [
            Dish(author=b, request_id=uuid4(), crack=root, body=f"Dish {i}", position=i + 2)
            for i in range(2000)
        ],
        batch_size=250,
    )
    root.refresh_from_db()
    api = client(a)
    assert root.total_count == root.direct_count == 2000
    with CaptureQueriesContext(connection) as q:
        result = api.get(f"/api/v1/cracks/{root.id}/dishes/?limit=50")
    assert len(q) == 3
    assert [d["position"] for d in result.data["results"]] == list(range(2001, 1951, -1))
    changes = api.get(f"/api/v1/cracks/{root.id}/events/?after=1999")
    assert [e["position"] for e in changes.data["results"]] == [2000, 2001]


@pytest.mark.django_db(transaction=True)
def test_refresh_token_has_one_winner(people):
    from accounts.services import InvalidCredentials, issue, rotate

    initial = issue(people[0])
    gate = Barrier(2, timeout=8)

    def refresh():
        gate.wait()
        try:
            return rotate(initial["refresh"])
        except InvalidCredentials:
            return None

    with ThreadPoolExecutor(2) as pool:
        tasks = [pool.submit(independent, refresh) for _ in range(2)]
        results = [task.result(timeout=10) for task in tasks]
    assert results.count(None) == 1
    winner = next(result for result in results if result)
    assert rotate(winner["refresh"])["user"] == people[0]
    assert people[0].devices.count() == 1
