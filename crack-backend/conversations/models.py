import random

from django.conf import settings
from django.db import models
from django.db.models import F, Q


def new_slot():
    return random.random()


class Entry(models.Model):
    author = models.ForeignKey(settings.AUTH_USER_MODEL, on_delete=models.PROTECT)
    request_id = models.UUIDField()
    body = models.CharField(max_length=500)
    created_at = models.DateTimeField(auto_now_add=True)

    class Meta:
        abstract = True
        constraints = [
            models.UniqueConstraint(
                fields=["author", "request_id"], name="%(class)s_request_unique"
            ),
            models.CheckConstraint(
                condition=Q(body__regex=r"[^[:space:]]"), name="%(class)s_nonempty"
            ),
        ]


class Crack(Entry):
    ended_at = models.DateTimeField(null=True)
    slot = models.FloatField(default=new_slot, editable=False)
    direct_count = models.PositiveIntegerField(default=0, editable=False)
    total_count = models.PositiveIntegerField(default=0, editable=False)

    @property
    def revision(self):
        return 1 + self.total_count + int(self.ended_at is not None)

    class Meta(Entry.Meta):
        indexes = [
            models.Index(
                fields=["slot", "id"], condition=Q(ended_at__isnull=True), name="crack_shuffle"
            ),
            models.Index(fields=["author", "-id"], name="crack_owner"),
            models.Index(fields=["-id"], condition=Q(ended_at__isnull=True), name="crack_open"),
            models.Index(fields=["-id"], condition=Q(ended_at__isnull=False), name="crack_ended"),
        ]
        constraints = Entry.Meta.constraints + [
            models.CheckConstraint(
                condition=Q(total_count__gte=F("direct_count")), name="crack_counts"
            ),
            models.CheckConstraint(
                condition=Q(ended_at__gte=F("created_at")), name="crack_end_time"
            ),
            models.CheckConstraint(condition=Q(slot__gte=0, slot__lt=1), name="slot_range"),
        ]


class Dish(Entry):
    crack = models.ForeignKey(Crack, on_delete=models.PROTECT, related_name="dishes")
    parent = models.ForeignKey("self", on_delete=models.PROTECT, null=True, related_name="replies")
    child_count = models.PositiveIntegerField(default=0, editable=False)
    position = models.PositiveIntegerField()

    class Meta(Entry.Meta):
        indexes = [models.Index(fields=["crack", "parent", "-id"], name="dish_siblings")]
        constraints = Entry.Meta.constraints + [
            models.UniqueConstraint(fields=["crack", "position"], name="dish_sequence"),
            models.UniqueConstraint(fields=["crack", "id"], name="dish_root_key"),
            models.CheckConstraint(condition=Q(parent_id__lt=F("id")), name="dish_older_parent"),
            models.CheckConstraint(condition=Q(position__gt=1), name="dish_position"),
        ]
