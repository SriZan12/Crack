import asyncio
import logging
from uuid import UUID

from asgiref.sync import async_to_sync
from channels.layers import get_channel_layer
from django.db import transaction
from django.shortcuts import get_object_or_404
from django.utils import timezone
from rest_framework.exceptions import PermissionDenied, ValidationError

from accounts.models import User
from accounts.services import lock_active
from common.api import Conflict
from safety.models import Hide

from .models import Crack, Dish
from .queries import roots

log = logging.getLogger("crack")


def group(pk: int) -> str:
    return f"crack.{pk}"


@async_to_sync
async def notify(crack_id: int) -> None:
    try:
        async with asyncio.timeout(1):
            await get_channel_layer().group_send(group(crack_id), {"type": "conversation.changed"})
    except Exception:
        # The durable history can still be read even when the channel layer is down.
        log.warning('{"event":"notification_failed","crack_id":%d}', crack_id)


def publish(pk: int) -> None:
    transaction.on_commit(lambda: notify(pk), robust=True)


def previous(
    model: type[Crack] | type[Dish], user: User, key: UUID, **values
) -> Crack | Dish | None:
    prior = model.objects.filter(author=user, request_id=key).select_related("author").first()
    if prior and any(getattr(prior, k) != v for k, v in values.items()):
        raise Conflict("That key was used with a different request.", "key_reused")
    return prior


@transaction.atomic
def create(user: User, key: UUID, body: str) -> tuple[Crack, bool]:
    user = lock_active(user)
    if prior := previous(Crack, user, key, body=body):
        return prior, False
    root = Crack.objects.create(author=user, body=body, request_id=key)
    publish(root.pk)
    return root, True


@transaction.atomic
def answer(
    user: User, pk: int, key: UUID, body: str, parent_id: int | None = None
) -> tuple[Dish, bool]:
    user = lock_active(user)
    prior = previous(Dish, user, key, body=body, crack_id=pk, parent_id=parent_id)
    root = get_object_or_404(roots(user).select_for_update(of=("self",)), pk=pk)
    if prior:
        return prior, False
    if root.ended_at:
        raise Conflict("This crack has ended.", "crack_ended")
    if parent_id is None and root.author_id == user.id:
        raise PermissionDenied("Reply to a Dish on your own crack.", "creator_direct")
    if parent_id is not None:
        if not root.dishes.filter(pk=parent_id).exists():
            raise ValidationError({"parent_id": "Choose a Dish in this crack."})
        if Hide.objects.filter(user=user, dish_id=parent_id).exists():
            raise PermissionDenied("Restore the hidden Dish first.", "hidden_parent")
    line = Dish.objects.create(
        author=user,
        crack=root,
        request_id=key,
        parent_id=parent_id,
        body=body,
        position=root.revision + 1,
    )
    publish(pk)
    return line, True


@transaction.atomic
def end(user: User, pk: int) -> Crack:
    user = lock_active(user)
    root = get_object_or_404(roots(user).select_for_update(of=("self",)), pk=pk)
    if root.author_id != user.pk:
        raise PermissionDenied("Only the creator can end a crack.", "owner_required")
    if root.ended_at is None:
        root.ended_at = timezone.now()
        root.save(update_fields=["ended_at"])
        publish(root.pk)
    return root
