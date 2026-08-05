alter table chart_search_request
    add column started_at timestamptz;

alter table chart_search_request
    add column execution_owner varchar(64);

alter table chart_search_request
    add column lease_expires_at timestamptz;

with interrupted as (
    update chart_search_request
    set status = 'FAILED',
        stage = 'FAILED',
        error_code = 'SEARCH_INTERRUPTED_BY_DEPLOYMENT',
        error_message = 'Search was interrupted while execution control was being deployed.',
        completed_at = current_timestamp,
        updated_at = current_timestamp
    where status in ('PENDING', 'RUNNING')
    returning assistant_message_id
)
update chat_message as message
set content = 'Search failed.',
    content_json = coalesce(message.content_json, '{}'::jsonb) || jsonb_build_object(
        'status', 'FAILED',
        'stage', 'FAILED',
        'message', 'Search failed.',
        'errorCode', 'SEARCH_INTERRUPTED_BY_DEPLOYMENT',
        'errorMessage', 'Search was interrupted while execution control was being deployed.'
    )
from interrupted
where message.id = interrupted.assistant_message_id;

create unique index uk_chart_search_request_active_thread
    on chart_search_request (thread_id)
    where status in ('PENDING', 'RUNNING');

create index idx_chart_search_request_active_lease
    on chart_search_request (lease_expires_at, id)
    where status in ('PENDING', 'RUNNING');

create index idx_chart_search_request_user_active
    on chart_search_request (user_id, status)
    where status in ('PENDING', 'RUNNING');
