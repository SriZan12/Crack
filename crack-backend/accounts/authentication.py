import hashlib

from django.utils import timezone
from drf_spectacular.extensions import OpenApiAuthenticationExtension
from rest_framework.authentication import BaseAuthentication, get_authorization_header
from rest_framework.exceptions import AuthenticationFailed

from .models import DeviceSession


def digest(raw):
    return hashlib.sha256(raw.encode()).hexdigest()


def authenticate_header_bytes(value):
    pieces = value.split()
    if len(pieces) != 2 or pieces[0].lower() != b"bearer" or len(pieces[1]) > 128:
        return None
    try:
        token = pieces[1].decode("ascii")
    except UnicodeDecodeError:
        return None
    return (
        DeviceSession.objects.select_related("user")
        .filter(access_hash=digest(token), access_until__gt=timezone.now(), user__is_active=True)
        .first()
    )


class DeviceAuth(BaseAuthentication):
    def authenticate_header(self, request):
        return "Bearer"

    def authenticate(self, request):
        auth = get_authorization_header(request)
        if not auth:
            return None
        device = authenticate_header_bytes(auth)
        if device is None:
            raise AuthenticationFailed("Invalid or expired access token.")
        return device.user, device


class BearerScheme(OpenApiAuthenticationExtension):
    target_class = "accounts.authentication.DeviceAuth"
    name = "deviceBearer"

    def get_security_definition(self, auto_schema):
        return {"type": "http", "scheme": "bearer"}
