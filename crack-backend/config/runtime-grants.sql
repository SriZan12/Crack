-- Run atomically as the schema owner after migrations. Unlisted objects stay private.
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM crack_app;
REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM crack_app;
GRANT SELECT, INSERT ON accounts_user, conversations_crack, conversations_dish, safety_report TO crack_app;
GRANT UPDATE (username, avatar, password, recovery_hash) ON accounts_user TO crack_app;
GRANT UPDATE (ended_at, direct_count, total_count) ON conversations_crack TO crack_app;
GRANT UPDATE (child_count) ON conversations_dish TO crack_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON accounts_devicesession TO crack_app;
GRANT SELECT, INSERT, DELETE ON safety_hide TO crack_app;
GRANT SELECT, DELETE ON django_session TO crack_app;
GRANT USAGE ON SEQUENCE accounts_user_id_seq, accounts_devicesession_id_seq,
    conversations_crack_id_seq, conversations_dish_id_seq, safety_report_id_seq,
    safety_hide_id_seq TO crack_app;
