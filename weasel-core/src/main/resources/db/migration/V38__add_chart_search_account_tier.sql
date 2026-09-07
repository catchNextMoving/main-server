alter table chart_search_request
    add column account_tier varchar(20) not null default 'FREE',
    add constraint ck_chart_search_request_account_tier check (account_tier in ('FREE', 'PAID'));
