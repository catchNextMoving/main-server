alter table chart_search_request
    add column effective_search_options_json jsonb;

alter table chart_search_request
    add column effective_search_options_hash varchar(64);
