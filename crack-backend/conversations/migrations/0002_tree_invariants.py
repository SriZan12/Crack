from django.db import migrations

FORWARD = """
ALTER TABLE conversations_dish ADD CONSTRAINT same_conversation
    FOREIGN KEY (crack_id, parent_id) REFERENCES conversations_dish (crack_id, id);

-- AFTER INSERT avoids incrementing counters for ON CONFLICT DO NOTHING.
CREATE FUNCTION count_accepted_dish() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE conversations_crack
       SET total_count = total_count + 1,
           direct_count = direct_count + (NEW.parent_id IS NULL)::int
     WHERE id = NEW.crack_id AND ended_at IS NULL AND NEW.position = total_count + 2
       AND (NEW.parent_id IS NOT NULL OR author_id <> NEW.author_id);
    IF NOT FOUND OR NEW.child_count <> 0 THEN
        RAISE EXCEPTION 'Invalid or closed conversation' USING ERRCODE='23514';
    END IF;
    IF NEW.parent_id IS NOT NULL THEN
        UPDATE conversations_dish SET child_count = child_count + 1
          WHERE id = NEW.parent_id AND crack_id = NEW.crack_id AND position < NEW.position;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Invalid parent' USING ERRCODE='23514';
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER count_dish AFTER INSERT ON conversations_dish
    FOR EACH ROW EXECUTE FUNCTION count_accepted_dish();

CREATE FUNCTION protect_conversation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Conversation history is permanent' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME = 'conversations_crack' THEN
        IF TG_OP = 'INSERT' THEN
            IF NEW.direct_count=0 AND NEW.total_count=0 AND NEW.ended_at IS NULL THEN
                RETURN NEW;
            END IF;
        ELSIF OLD.ended_at IS NULL AND (
            (pg_trigger_depth() > 1 AND
             (to_jsonb(OLD) - 'direct_count' - 'total_count') =
             (to_jsonb(NEW) - 'direct_count' - 'total_count')) OR
            (to_jsonb(OLD) - 'ended_at') = (to_jsonb(NEW) - 'ended_at')) THEN
            RETURN NEW;
        END IF;
    ELSIF pg_trigger_depth() > 1 AND
          (to_jsonb(OLD) - 'child_count') = (to_jsonb(NEW) - 'child_count') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'Immutable conversation' USING ERRCODE='23514';
END $$;
CREATE TRIGGER guard_crack BEFORE INSERT OR UPDATE OR DELETE ON conversations_crack
    FOR EACH ROW EXECUTE FUNCTION protect_conversation();
CREATE TRIGGER guard_dish BEFORE UPDATE OR DELETE ON conversations_dish
    FOR EACH ROW EXECUTE FUNCTION protect_conversation();
"""
REVERSE = """
DROP TRIGGER guard_dish ON conversations_dish;
DROP TRIGGER guard_crack ON conversations_crack;
DROP FUNCTION protect_conversation();
DROP TRIGGER count_dish ON conversations_dish;
DROP FUNCTION count_accepted_dish();
ALTER TABLE conversations_dish DROP CONSTRAINT same_conversation;
"""

class Migration(migrations.Migration):
    dependencies = [("conversations", "0001_initial")]
    operations = [migrations.RunSQL(FORWARD, REVERSE)]
