"""Accept a single client address only from a configured TLS terminator."""

from ipaddress import ip_address

from django.conf import settings
from django.http import JsonResponse


def address(value):
    if not value or "%" in value:
        raise ValueError
    ip = ip_address(value)
    return getattr(ip, "ipv4_mapped", None) or ip


def client_address(peer, forwarded, proto):
    remote = address(peer)
    if not settings.TRUSTED_PROXIES:
        return remote
    if proto != "https" or not any(remote in net for net in settings.TRUSTED_PROXIES):
        raise ValueError
    # Proxies must overwrite this field. Lists and malformed addresses are ambiguous.
    return address(forwarded)


class ProxyBoundary:
    def __init__(self, get_response):
        self.get_response = get_response

    def __call__(self, request):
        meta = request.META
        if settings.TRUSTED_PROXIES:
            try:
                client = client_address(
                    meta.get("REMOTE_ADDR"),
                    meta.pop("HTTP_X_FORWARDED_FOR", None),
                    meta.get("HTTP_X_FORWARDED_PROTO"),
                )
            except ValueError:
                return JsonResponse({"code": "forbidden", "detail": "Invalid proxy."}, status=403)
            meta["REMOTE_ADDR"] = str(client)
        # Validate the Host before any redirects, static files or view dispatch.
        request.get_host()
        claimed = meta.get("HTTP_X_CRACK_ENVIRONMENT")
        if (
            request.path_info.startswith("/api/v1/")
            and claimed is not None
            and claimed != settings.CRACK_ENV
        ):
            return JsonResponse(
                {"code": "environment_mismatch", "detail": "Check the app environment."}, status=403
            )
        return self.get_response(request)
