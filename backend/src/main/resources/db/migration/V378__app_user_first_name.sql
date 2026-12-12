-- TV-378: optional first name kept in the profile, used only for booking matching (TV-354).
-- It lives on the user row, so account erasure (DELETE FROM app_user) removes it with the user.
ALTER TABLE app_user
    ADD COLUMN first_name        VARCHAR(100) NULL,
    ADD COLUMN first_name_source VARCHAR(10)  NULL,
    ADD CONSTRAINT app_user_first_name_source_chk CHECK (first_name_source IN ('GOOGLE', 'USER')),
    ADD CONSTRAINT app_user_first_name_pair_chk CHECK ((first_name IS NULL) = (first_name_source IS NULL));
