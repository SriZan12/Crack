from rest_framework import serializers

from accounts.serializers import Profile
from common.api import MAX_ID, Page, Strict

from .models import Crack, Dish


class Publish(Strict):
    body = serializers.CharField(max_length=500)


class Reply(Publish):
    parent_id = serializers.IntegerField(
        min_value=1, max_value=MAX_ID, required=False, allow_null=True
    )


class History(Page):
    status = serializers.ChoiceField(choices=("open", "ended", "all"), default="open")


class Discover(Strict):
    limit = serializers.IntegerField(default=2, min_value=1, max_value=50)
    exclude = serializers.ListField(
        child=serializers.IntegerField(min_value=1, max_value=MAX_ID),
        max_length=100,
        default=list,
        required=False,
    )


class Since(Strict):
    after = serializers.IntegerField(min_value=0, max_value=MAX_ID, default=0)
    limit = serializers.IntegerField(min_value=1, max_value=50, default=20)


class Root(serializers.ModelSerializer):
    author = Profile()
    revision = serializers.IntegerField()

    class Meta:
        model = Crack
        fields = [
            "id",
            "author",
            "body",
            "created_at",
            "ended_at",
            "direct_count",
            "total_count",
            "revision",
        ]


class Line(serializers.ModelSerializer):
    hidden = serializers.BooleanField(default=False)
    crack_id = serializers.IntegerField()
    parent_id = serializers.IntegerField(allow_null=True)
    author = Profile(allow_null=True)
    body = serializers.CharField(allow_null=True)

    class Meta:
        model = Dish
        fields = [
            "id",
            "author",
            "body",
            "created_at",
            "crack_id",
            "parent_id",
            "child_count",
            "position",
            "hidden",
        ]

    def to_representation(self, instance):
        data = super().to_representation(instance)
        if data["hidden"]:
            data.update(author=None, body=None)
        return data


class DiscoverResult(serializers.Serializer):
    results = Root(many=True)
    previews = Line(many=True)


class FeedPage(DiscoverResult):
    next_before = serializers.IntegerField(allow_null=True)


class Change(serializers.Serializer):
    type = serializers.ChoiceField(choices=["crack.created", "dish.created", "crack.ended"])
    crack_id = serializers.IntegerField()
    position = serializers.IntegerField()
    dish_id = serializers.IntegerField(allow_null=True)
    parent_id = serializers.IntegerField(allow_null=True)


class ChangePage(serializers.Serializer):
    results = Change(many=True)
    revision = serializers.IntegerField()
    next_after = serializers.IntegerField(allow_null=True)
