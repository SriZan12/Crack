from django.db import transaction
from django.shortcuts import get_object_or_404
from rest_framework import serializers
from rest_framework.exceptions import PermissionDenied
from rest_framework.response import Response
from rest_framework.views import APIView

from accounts.services import lock_active
from common.api import MAX_ID, Page, Strict, clean, contract, page, paged
from conversations.queries import lines

from .models import Hide, Report


class TargetInput(Strict):
    crack_id = serializers.IntegerField(min_value=1, max_value=MAX_ID, required=False)
    dish_id = serializers.IntegerField(min_value=1, max_value=MAX_ID, required=False)

    def validate(self, attrs):
        if ("crack_id" in attrs) == ("dish_id" in attrs):
            raise serializers.ValidationError("Choose exactly one target.")
        return attrs


class ReportInput(TargetInput):
    reason = serializers.CharField(max_length=300)


class Receipt(serializers.Serializer):
    id = serializers.IntegerField()
    crack_id = serializers.IntegerField(allow_null=True)
    dish_id = serializers.IntegerField(allow_null=True)
    created_at = serializers.DateTimeField()


@transaction.atomic
def record(user, model, attrs):
    user = lock_active(user)
    reason = attrs.pop("reason", None)
    if "crack_id" in attrs:
        # Permit report-after-hide and duplicate hide requests.
        from conversations.models import Crack

        target = get_object_or_404(Crack, pk=attrs["crack_id"])
    else:
        target = get_object_or_404(lines(user), pk=attrs["dish_id"])
    if target.author_id == user.id:
        raise PermissionDenied("Choose another member’s content.")
    obj, created = model.objects.get_or_create(
        user=user, **attrs, defaults={"reason": reason} if reason else {}
    )
    return Response(Receipt(obj).data, status=201 if created else 200)


class HiddenView(APIView):
    @contract(paged(Receipt), query=Page)
    def get(self, request):
        return page(
            Hide.objects.filter(user=request.user), Receipt, clean(Page, request.query_params)
        )

    @contract({201: Receipt, 200: Receipt}, body=TargetInput)
    def post(self, request):
        return record(request.user, Hide, clean(TargetInput, request.data))


class RestoreView(APIView):
    @contract({204: None})
    @transaction.atomic
    def delete(self, request, pk):
        user = lock_active(request.user)
        get_object_or_404(Hide, user=user, pk=pk).delete()
        return Response(status=204)


class ReportView(APIView):
    @contract({201: Receipt, 200: Receipt}, body=ReportInput)
    def post(self, request):
        return record(request.user, Report, clean(ReportInput, request.data))
