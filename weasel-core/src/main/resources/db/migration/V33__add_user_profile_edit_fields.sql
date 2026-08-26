alter table user_account
    add column contact_phone_e164 varchar(20),
    add column nickname_changed_at timestamp;

alter table user_account
    add constraint ck_user_account_nickname
        check (char_length(trim(nickname)) between 1 and 60),
    add constraint ck_user_account_contact_phone_e164
        check (contact_phone_e164 is null or contact_phone_e164 ~ '^\+8210[0-9]{8}$');
