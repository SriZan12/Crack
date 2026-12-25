from django.core.exceptions import RequestDataTooBig
from django.http import JsonResponse, QueryDict
from drf_spectacular.types import OpenApiTypes
from drf_spectacular.utils import OpenApiParameter, extend_schema, inline_serializer
from rest_framework import serializers
from rest_framework.exceptions import APIException
from rest_framework.response import Response
from rest_framework.views import exception_handler

MAX_ID = 2**63 - 1


class Conflict(APIException):
    status_code = 409
    default_code = "conflict"


class Problem(serializers.Serializer):
    code = serializers.CharField()
    detail = serializers.CharField()
    fields = serializers.JSONField(required=False)


def error_response(exc, context):
    if isinstance(exc, RequestDataTooBig):
        return Response({"code": "too_large", "detail": "Request is too large."}, status=413)
    response = exception_handler(exc, context)
    if response is None:
        return None
    payload = response.data
    if (
        isinstance(payload, dict)
        and "detail" in payload
        and not isinstance(exc, serializers.ValidationError)
    ):
        detail = payload["detail"]
        response.data = {"code": getattr(detail, "code", "error"), "detail": str(detail)}
    else:
        response.data = {
            "code": "invalid",
            "detail": "Check the submitted fields.",
            "fields": payload,
        }
    return response


def missing(request, exception):
    return JsonResponse({"code": "not_found", "detail": "Resource not found."}, status=404)


def failed(request):
    return JsonResponse({"code": "server_error", "detail": "Request failed."}, status=500)


class Strict(serializers.Serializer):
    def to_internal_value(self, data):
        if isinstance(data, dict):
            errors = {}
            for key, value in data.items():
                field = self.fields.get(key)
                if field is None:
                    errors[key] = "Unknown field."
                elif isinstance(data, QueryDict) or value is None:
                    # URL parameters arrive as strings. DRF enforces nullability.
                    continue
                elif isinstance(field, serializers.CharField) and not isinstance(value, str):
                    errors[key] = "Expected a string."
                elif isinstance(field, serializers.IntegerField) and type(value) is not int:
                    errors[key] = "Expected an integer."
            if errors:
                raise serializers.ValidationError(errors)
        return super().to_internal_value(data)


def clean(schema, data):
    obj = schema(data=data)
    obj.is_valid(raise_exception=True)
    return obj.validated_data


class Page(Strict):
    before = serializers.IntegerField(min_value=1, max_value=MAX_ID, required=False)
    limit = serializers.IntegerField(min_value=1, max_value=50, default=20)


def paged(schema):
    return inline_serializer(
        name=schema.__name__ + "Page",
        fields={
            "results": schema(many=True),
            "next_before": serializers.IntegerField(allow_null=True),
        },
    )


def page(queryset, schema, params):
    if before := params.get("before"):
        queryset = queryset.filter(pk__lt=before)
    count = params["limit"]
    rows = list(queryset.order_by("-pk")[: count + 1])
    return Response(
        {
            "results": schema(rows[:count], many=True).data,
            "next_before": rows[count - 1].pk if len(rows) > count else None,
        }
    )


def contract(success, *, body=None, query=None, key=False, **kwargs):
    parameters = [query] if query else []
    if key:
        parameters.append(
            OpenApiParameter(
                "Idempotency-Key",
                OpenApiTypes.UUID,
                location="header",
                required=True,
                description="UUID persisted by the caller across retries.",
            )
        )
    responses = success if isinstance(success, dict) else {200: success}
    return extend_schema(
        request=body,
        parameters=parameters,
        responses={
            **responses,
            **dict.fromkeys([400, 401, 403, 404, 409, 413, 415, 429, 500], Problem),
        },
        **kwargs,
    )
