alter table user_account
    drop constraint ck_user_account_nickname,
    drop constraint ck_user_account_contact_phone_e164;

alter table user_account
    alter column nickname type varchar(15),
    alter column contact_phone_e164 type varchar(16),
    add constraint ck_user_account_nickname
        check (char_length(trim(nickname)) between 1 and 15),
    add constraint ck_user_account_contact_phone_e164
        check (contact_phone_e164 is null or contact_phone_e164 ~ '^\+[1-9][0-9]{3,14}$');
