from django.conf import settings
from django.core.management.base import BaseCommand
from django.db import connection, transaction


class Command(BaseCommand):
    help = "Apply Crack's explicit table grants as the migration owner on a dedicated database."

    @transaction.atomic
    def handle(self, **options):
        sql = (settings.BASE_DIR / "config" / "runtime-grants.sql").read_text()
        with connection.cursor() as cursor:
            cursor.execute(sql)
        self.stdout.write("Updated crack_app privileges.")
