import unicodedata

from rest_framework import serializers

from common.api import Strict

from .models import Avatar, User


class Profile(serializers.ModelSerializer):
    class Meta:
        model = User
        fields = ["id", "username", "avatar"]


def normalize(value):
    name = unicodedata.normalize("NFKC", value.removeprefix("@")).casefold()
    if (
        not 1 <= len(name) <= 16
        or not any(c.isalnum() or c == "_" for c in name)
        or any(c != "_" and unicodedata.category(c)[0] not in "LMN" for c in name)
    ):
        raise serializers.ValidationError("Use 1-16 letters, numbers or underscores.")
    return name


class Update(Strict):
    username = serializers.CharField(max_length=17, required=False)
    avatar = serializers.ChoiceField(choices=Avatar.choices, required=False)

    def validate_username(self, value):
        return normalize(value)

    def validate(self, attrs):
        if not attrs:
            raise serializers.ValidationError("Provide a name or avatar.")
        return attrs


class Credentials(Strict):
    username = serializers.CharField(max_length=17)
    password = serializers.CharField(trim_whitespace=False, max_length=256, write_only=True)

    def validate_username(self, value):
        return normalize(value)


class Signup(Credentials):
    password = serializers.CharField(
        trim_whitespace=False, min_length=10, max_length=256, write_only=True
    )
    avatar = serializers.ChoiceField(choices=Avatar.choices, default=Avatar.LIME)


class Recovery(Strict):
    recovery_code = serializers.CharField(max_length=128, write_only=True)
    password = serializers.CharField(
        trim_whitespace=False, min_length=10, max_length=256, write_only=True
    )


class Refresh(Strict):
    refresh = serializers.CharField(max_length=128, write_only=True)


class Tokens(serializers.Serializer):
    user = Profile()
    access = serializers.CharField()
    refresh = serializers.CharField()
    access_until = serializers.DateTimeField()
    refresh_until = serializers.DateTimeField()


class Recovered(Tokens):
    recovery_code = serializers.CharField()
