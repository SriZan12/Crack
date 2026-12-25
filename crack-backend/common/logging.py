import json
import logging
import time
import uuid

from django.conf import settings
from django.db import DatabaseError, connection
from django.http import JsonResponse
from redis import Redis
from redis.exceptions import RedisError

log = logging.getLogger("crack")


class RequestLog:
    def __init__(self, get_response):
        self.get_response = get_response

    def process_view(self, request, view, args, kwargs):
        if "pk" in kwargs and not 0 < kwargs["pk"] < 2**63:
            return JsonResponse({"code": "not_found", "detail": "Resource not found."}, status=404)

    def __call__(self, request):
        start = time.monotonic()
        rid = uuid.uuid4().hex
        size = request.META.get("CONTENT_LENGTH") or "0"
        if request.path.startswith("/api/") and (
            len(size) > 12
            or not size.isascii()
            or not size.isdecimal()
            or int(size) > settings.DATA_UPLOAD_MAX_MEMORY_SIZE
        ):
            response = JsonResponse(
                {"code": "too_large", "detail": "Request is too large."}, status=413
            )
        else:
            response = self.get_response(request)
        response["X-Request-ID"] = rid
        if request.path.startswith("/api/"):
            response["Cache-Control"] = "private, no-store"
        log.info(
            json.dumps(
                {
                    "request_id": rid,
                    "method": request.method,
                    "route": getattr(request.resolver_match, "route", None),
                    "status": response.status_code,
                    "ms": round((time.monotonic() - start) * 1000, 2),
                }
            )
        )
        return response


def live(request):
    return JsonResponse({"live": True})


def ready(request):
    try:
        with connection.cursor() as cur:
            cur.execute("SELECT 1 FROM conversations_crack LIMIT 1")
        with Redis.from_url(
            settings.REDIS_URL, socket_connect_timeout=1, socket_timeout=1
        ) as redis:
            redis.ping()
    except (DatabaseError, RedisError):
        return JsonResponse({"ready": False}, status=503)
    return JsonResponse({"ready": True})
