from django.core.management.base import BaseCommand
from django.utils import timezone

from accounts.models import DeviceSession


class Command(BaseCommand):
    help = "Delete device sessions after their absolute refresh expiry."

    def handle(self, **options):
        deleted, _ = DeviceSession.objects.filter(refresh_until__lte=timezone.now()).delete()
        self.stdout.write(f"Removed {deleted} expired sessions.")
