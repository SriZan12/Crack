from asgiref.sync import sync_to_async
from django.contrib.auth.hashers import make_password, verify_password
from django.contrib.auth.models import AbstractUser
from django.db import models


class Avatar(models.TextChoices):
    LIME = "lime"
    PEACH = "peach"
    LILAC = "lilac"
    SKY = "sky"
    HEART = "heart"


class User(AbstractUser):
    username = models.CharField(max_length=16, unique=True)
    avatar = models.CharField(max_length=8, choices=Avatar, default=Avatar.LIME)
    recovery_hash = models.CharField(max_length=64, unique=True, null=True, editable=False)

    def check_password(self, raw_password):
        valid, needs_upgrade = verify_password(raw_password, self.password)
        if not valid or not needs_upgrade or self.pk is None:
            return valid
        # A slow transparent rehash must never overwrite a concurrent password reset.
        upgraded = make_password(raw_password)
        previous = type(self).objects.filter(pk=self.pk, password=self.password)
        if not previous.update(password=upgraded):
            return False
        self.password = upgraded
        return True

    async def acheck_password(self, raw_password):
        return await sync_to_async(self.check_password)(raw_password)

    def set_password(self, raw_password):
        super().set_password(raw_password)
        self.recovery_hash = None

    def set_unusable_password(self):
        super().set_unusable_password()
        self.recovery_hash = None

    def save(self, *args, **kwargs):
        # Persist recovery-code invalidation even for partial password saves.
        fields = kwargs.get("update_fields")
        if fields is not None and "password" in fields:
            kwargs["update_fields"] = {*fields, "recovery_hash"}
        super().save(*args, **kwargs)

    class Meta:
        constraints = [
            models.CheckConstraint(
                condition=models.Q(avatar__in=Avatar.values), name="avatar_valid"
            ),
            models.CheckConstraint(condition=~models.Q(username=""), name="username_nonblank"),
        ]


class DeviceSession(models.Model):
    user = models.ForeignKey(User, on_delete=models.CASCADE, related_name="devices")
    access_hash = models.CharField(max_length=64, unique=True)
    refresh_hash = models.CharField(max_length=64, unique=True)
    access_until = models.DateTimeField()
    refresh_until = models.DateTimeField(db_index=True)
    created_at = models.DateTimeField(auto_now_add=True)
