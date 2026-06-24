alter table chart_search_request
    add column stage varchar(40);

alter table chart_search_request
    add column input_pattern_json jsonb;

alter table chart_search_request
    add column search_context_json jsonb;

update chart_search_request
set stage = case
    when status = 'SUCCEEDED' then 'COMPLETED'
    when status in ('FAILED', 'CANCELLED') then 'FAILED'
    when status = 'NEEDS_INPUT' then 'INPUT_PATTERN_READY'
    when status = 'RUNNING' then 'ANALYZING_IMAGE'
    else 'REQUEST_ACCEPTED'
end;

alter table chart_search_request
    alter column stage set not null;

alter table chart_search_request
    add constraint ck_chart_search_request_stage
        check (stage in (
            'REQUEST_ACCEPTED',
            'ANALYZING_IMAGE',
            'INPUT_PATTERN_READY',
            'SEARCHING',
            'COMPLETED',
            'FAILED'
        ));
