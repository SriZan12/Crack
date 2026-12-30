import random

from django.db.models import Exists, OuterRef, Subquery
from django.shortcuts import get_object_or_404
from rest_framework.exceptions import ValidationError

from safety.models import Hide

from .models import Crack, Dish


def roots(user):
    hidden = Hide.objects.filter(user=user, crack_id=OuterRef("pk"))
    return Crack.objects.exclude(Exists(hidden)).select_related("author")


def visible_root(user, pk):
    return get_object_or_404(roots(user), pk=pk)


def lines(user):
    hides = Hide.objects.filter(user=user)
    return (
        Dish.objects.select_related("author")
        .exclude(Exists(hides.filter(crack_id=OuterRef("crack_id"))))
        .annotate(hidden=Exists(hides.filter(dish_id=OuterRef("pk"))))
    )


def discover(user, limit, exclude):
    qs = roots(user).filter(ended_at=None).exclude(pk__in=exclude).order_by("slot", "id")
    pivot = random.random()
    batch = list(qs.filter(slot__gte=pivot)[:limit])
    if len(batch) < limit:
        batch += list(qs.filter(slot__lt=pivot)[: limit - len(batch)])
    return batch


def previews(user, root_ids):
    """One visible direct Dish per root, with a bounded sibling lookup per strip."""
    latest = (
        lines(user)
        .filter(crack_id=OuterRef("pk"), parent=None, hidden=False)
        .order_by("-id")
        .values("pk")[:1]
    )
    ids = Crack.objects.filter(pk__in=root_ids).values(preview=Subquery(latest))
    return Dish.objects.filter(pk__in=ids).select_related("author")


def events(crack, after, limit):
    """Bound each page to the revision observed on the original root read."""
    end = crack.revision
    if after > end:
        raise ValidationError({"after": "Cursor is ahead of this conversation."})
    high = min(end, after + limit)
    changes = []

    def append(kind, pos, line=None, parent=None):
        changes.append(
            dict(type=kind, crack_id=crack.id, position=pos, dish_id=line, parent_id=parent)
        )

    if after == 0:
        append("crack.created", 1)
    if high > max(1, after):
        rows = crack.dishes.filter(position__gt=after, position__lte=high).order_by("position")
        for pos, dish_id, parent_id in rows.values_list("position", "id", "parent_id"):
            append("dish.created", pos, dish_id, parent_id)
        if crack.ended_at and high == end:
            append("crack.ended", end)
    return {"results": changes, "revision": end, "next_after": high if high < end else None}
