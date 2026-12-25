from django.db import migrations

FORWARD = """
CREATE FUNCTION revoke_member_devices() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM accounts_devicesession WHERE user_id = NEW.id;
    RETURN NEW;
END $$;

CREATE TRIGGER revoke_devices AFTER UPDATE OF password, is_active ON accounts_user
    FOR EACH ROW WHEN (
        OLD.password IS DISTINCT FROM NEW.password OR (OLD.is_active AND NOT NEW.is_active)
    ) EXECUTE FUNCTION revoke_member_devices();
"""

REVERSE = """
DROP TRIGGER revoke_devices ON accounts_user;
DROP FUNCTION revoke_member_devices();
"""


class Migration(migrations.Migration):
    dependencies = [("accounts", "0001_initial")]
    operations = [migrations.RunSQL(FORWARD, REVERSE)]
