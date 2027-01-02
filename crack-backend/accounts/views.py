from django.conf import settings
from django.shortcuts import get_object_or_404
from rest_framework.exceptions import PermissionDenied
from rest_framework.permissions import AllowAny
from rest_framework.response import Response
from rest_framework.throttling import ScopedRateThrottle
from rest_framework.views import APIView

from common.api import clean, contract
from common.proxy import address

from . import services
from .models import User
from .serializers import Credentials, Profile, Recovered, Recovery, Refresh, Signup, Tokens, Update


class Public(APIView):
    authentication_classes = []
    permission_classes = [AllowAny]
    throttle_classes = [ScopedRateThrottle]
    throttle_scope = "identity"


class RegisterView(Public):
    @contract({201: Recovered}, body=Signup)
    def post(self, request):
        try:
            client = address(request.META.get("REMOTE_ADDR"))
        except ValueError:
            client = None
        if client is None or not any(
            client in network for network in settings.REGISTRATION_NETWORKS
        ):
            raise PermissionDenied(
                "Registration is closed on this network.", code="registration_closed"
            )
        result = services.set_credentials(**clean(Signup, request.data))
        return Response(Recovered(result).data, status=201)


class LoginView(Public):
    @contract(Tokens, body=Credentials)
    def post(self, request):
        return Response(Tokens(services.login(**clean(Credentials, request.data))).data)


class RecoverView(Public):
    @contract(Recovered, body=Recovery)
    def post(self, request):
        result = services.set_credentials(**clean(Recovery, request.data))
        return Response(Recovered(result).data)


class RefreshView(Public):
    throttle_scope = "refresh"

    @contract(Tokens, body=Refresh)
    def post(self, request):
        return Response(Tokens(services.rotate(**clean(Refresh, request.data))).data)


class LogoutView(APIView):
    @contract({204: None})
    def post(self, request):
        request.auth.delete()
        return Response(status=204)


class MeView(APIView):
    @contract(Profile)
    def get(self, request):
        return Response(Profile(request.user).data)

    @contract(Profile, body=Update)
    def patch(self, request):
        user = services.edit_profile(request.user, clean(Update, request.data))
        return Response(Profile(user).data)


class UserView(APIView):
    @contract(Profile)
    def get(self, request, pk):
        return Response(Profile(get_object_or_404(User, pk=pk, is_active=True)).data)
