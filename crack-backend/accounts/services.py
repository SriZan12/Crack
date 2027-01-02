import secrets
from datetime import timedelta

from django.conf import settings
from django.contrib.auth import authenticate
from django.contrib.auth.password_validation import validate_password
from django.core.exceptions import ValidationError as DjangoError
from django.db import IntegrityError, transaction
from django.utils import timezone
from rest_framework import serializers
from rest_framework.exceptions import APIException, AuthenticationFailed

from common.api import Conflict

from .authentication import digest
from .models import DeviceSession, User


class InvalidCredentials(APIException):
    status_code = 401
    default_detail = "Credentials are invalid or expired."
    default_code = "invalid_credentials"


def check_password(user: User, password: str) -> None:
    try:
        validate_password(password, user)
    except DjangoError as e:
        raise serializers.ValidationError({"password": e.messages}) from e


def issue(user: User, device: DeviceSession | None = None) -> dict:
    access, refresh = secrets.token_urlsafe(32), secrets.token_urlsafe(32)
    now = timezone.now()
    device = device or DeviceSession(
        user=user, refresh_until=now + timedelta(seconds=settings.REFRESH_SECONDS)
    )
    device.access_hash = digest(access)
    device.refresh_hash = digest(refresh)
    device.access_until = min(
        device.refresh_until, now + timedelta(seconds=settings.ACCESS_SECONDS)
    )
    device.save()
    return dict(
        user=user,
        access=access,
        refresh=refresh,
        access_until=device.access_until,
        refresh_until=device.refresh_until,
    )


def save_profile(user: User) -> None:
    try:
        with transaction.atomic():
            if user._state.adding:
                user.save(force_insert=True)
            else:
                # Keep writes within the runtime role's allowed profile columns.
                user.save(update_fields=["username", "avatar", "password", "recovery_hash"])
    except IntegrityError as e:
        if getattr(e.__cause__, "sqlstate", "") != "23505":
            raise
        raise Conflict("Username is already in use.", "username_taken") from e


def lock_active(user: User) -> User:
    """Inside an atomic write, lock the actor before any conversation rows."""
    locked = User.objects.select_for_update(no_key=True).filter(pk=user.pk).first()
    if locked is None or not locked.is_active or locked.password != user.password:
        raise AuthenticationFailed("Account credentials have changed.")
    return locked


@transaction.atomic
def edit_profile(user: User, changes: dict) -> User:
    locked = lock_active(user)
    for k, v in changes.items():
        setattr(locked, k, v)
    save_profile(locked)
    return locked


@transaction.atomic
def set_credentials(password: str, recovery_code: str | None = None, **profile) -> dict:
    if recovery_code is not None:
        user = (
            User.objects.select_for_update()
            .filter(recovery_hash=digest(recovery_code), is_active=True)
            .first()
        )
        if user is None:
            raise InvalidCredentials()
    else:
        user = User(**profile)
    check_password(user, password)
    code = secrets.token_urlsafe(32)
    user.set_password(password)
    user.recovery_hash = digest(code)
    save_profile(user)
    return dict(**issue(user), recovery_code=code)


def login(username: str, password: str) -> dict:
    user = authenticate(username=username, password=password)
    if not user:
        raise InvalidCredentials()
    with transaction.atomic():
        locked = User.objects.select_for_update().filter(pk=user.pk, is_active=True).first()
        if locked is None or locked.username != username or locked.password != user.password:
            raise InvalidCredentials()
        return issue(locked)


@transaction.atomic
def rotate(refresh: str) -> dict:
    device = (
        DeviceSession.objects.select_for_update(of=("self",))
        .select_related("user")
        .filter(
            refresh_hash=digest(refresh), refresh_until__gt=timezone.now(), user__is_active=True
        )
        .first()
    )
    if device is None or device.refresh_until <= timezone.now():
        raise InvalidCredentials()
    return issue(device.user, device)
