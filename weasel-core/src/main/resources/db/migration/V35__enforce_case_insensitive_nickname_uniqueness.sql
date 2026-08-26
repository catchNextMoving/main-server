create unique index uk_user_account_nickname_ci
    on user_account (lower(nickname));
