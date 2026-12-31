from uuid import NAMESPACE_URL, uuid5

from django.conf import settings
from django.core.management.base import BaseCommand, CommandError
from django.db import transaction

from accounts.models import User
from conversations import services


def key(name):
    return uuid5(NAMESPACE_URL, "crack.local/sample/" + name)


class Command(BaseCommand):
    help = "Load repeatable development conversations. Sample authors cannot sign in."

    @transaction.atomic
    def handle(self, **options):
        if not settings.DEBUG:
            raise CommandError("Demo data is available only in debug mode.")
        people = []
        for name, avatar in [
            ("alex", "lime"),
            ("james", "peach"),
            ("sarah", "lilac"),
            ("ivy", "sky"),
            ("zoe", "heart"),
        ]:
            username = "demo_" + name
            user = User.objects.filter(username=username).first()
            if user is None:
                user = User.objects.create_user(username=username, avatar=avatar)
            elif user.has_usable_password() or user.is_staff:
                raise CommandError("Existing account in the demo namespace.")
            people.append(user)
        a, b, c, ivy, zoe = people
        root, _ = services.create(a, key("chef"), "My cooking brings the whole building together.")
        first, _ = services.answer(
            b, root.pk, key("parking"), "Yeah, in the parking lot. In pajamas."
        )
        services.answer(c, root.pk, key("fire"), "Your regulars arrive in a fire truck.")
        reply, _ = services.answer(
            a, root.pk, key("plate"), "And you still came down with a plate.", first.pk
        )
        services.answer(b, root.pk, key("proof"), "Someone had to collect evidence.", reply.pk)
        services.create(b, key("chat"), "I count carrying this group chat as strength training.")
        for slug, owner, joke, guest, comeback in [
            ("plants", a, "My houseplants started a support group.", b, "They meet at the sink."),
            (
                "marathon",
                c,
                "I run marathons. Mostly on Netflix.",
                ivy,
                "Your remote deserves a medal.",
            ),
            ("salary", ivy, "My salary loves to travel.", c, "First stop, your landlord."),
            ("beach", b, "I have a beach body.", zoe, "Which beach lost it?"),
            ("gym", zoe, "I joined a gym for the community.", a, "We miss you."),
            ("alarm", ivy, "My alarm and I are on a break.", zoe, "Nine minutes, as usual."),
        ]:
            setup, _ = services.create(owner, key(slug), joke)
            services.answer(guest, setup.pk, key(slug + "-dish"), comeback)
        archive, _ = services.create(c, key("screen"), "My screen time is down 40%!")
        services.answer(a, archive.pk, key("tablet"), "Congratulations on the new iPad.")
        services.end(c, archive.pk)
        self.stdout.write("Demo ready. Register your own user to join.")
