from django.conf import settings
from django.db import models
from django.db.models import Q


class Target(models.Model):
    user = models.ForeignKey(settings.AUTH_USER_MODEL, on_delete=models.CASCADE)
    crack = models.ForeignKey("conversations.Crack", null=True, on_delete=models.PROTECT)
    dish = models.ForeignKey("conversations.Dish", null=True, on_delete=models.PROTECT)
    created_at = models.DateTimeField(auto_now_add=True)

    class Meta:
        abstract = True
        constraints = [
            models.CheckConstraint(
                condition=Q(crack__isnull=True) ^ Q(dish__isnull=True), name="%(class)s_one_target"
            ),
            models.UniqueConstraint(fields=["user", "crack"], name="%(class)s_root_once"),
            models.UniqueConstraint(fields=["user", "dish"], name="%(class)s_dish_once"),
        ]


class Hide(Target):
    pass


class Report(Target):
    reason = models.CharField(max_length=300)
    reviewed = models.BooleanField(default=False)

    class Meta(Target.Meta):
        indexes = [models.Index(fields=["reviewed", "created_at"], name="report_queue")]
