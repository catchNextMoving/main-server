create table search_engine_definition (
    engine_id varchar(80) primary key,
    display_name varchar(120) not null,
    enabled boolean not null default false,
    admin_selectable boolean not null default false,
    default_engine boolean not null default false,
    required_artifact_count integer not null default 0,
    created_at timestamptz not null default current_timestamp,
    updated_at timestamptz not null default current_timestamp,
    constraint ck_search_engine_definition_id
        check (engine_id ~ '^[a-z0-9][a-z0-9._-]{0,79}$'),
    constraint ck_search_engine_definition_artifact_count
        check (required_artifact_count >= 0)
);

create unique index uk_search_engine_definition_default
    on search_engine_definition (default_engine)
    where default_engine;

create table search_engine_artifact_build (
    engine_id varchar(80) not null,
    artifact_key varchar(160) not null,
    shard_key varchar(160) not null default '',
    status varchar(30) not null default 'PENDING',
    checkpoint_json jsonb not null default '{}'::jsonb,
    copied_row_count bigint not null default 0,
    source_row_count bigint,
    artifact_row_count bigint,
    index_name varchar(160),
    started_at timestamptz,
    updated_at timestamptz not null default current_timestamp,
    completed_at timestamptz,
    error_message text,
    constraint pk_search_engine_artifact_build
        primary key (engine_id, artifact_key, shard_key),
    constraint fk_search_engine_artifact_build_engine
        foreign key (engine_id) references search_engine_definition(engine_id),
    constraint ck_search_engine_artifact_build_status
        check (status in (
            'PENDING', 'COPYING', 'COPIED', 'INDEXING', 'VALIDATING',
            'READY', 'ACTIVE', 'FAILED', 'RETIRED'
        )),
    constraint ck_search_engine_artifact_build_counts
        check (
            copied_row_count >= 0
            and (source_row_count is null or source_row_count >= 0)
            and (artifact_row_count is null or artifact_row_count >= 0)
        )
);

create index idx_search_engine_artifact_build_status
    on search_engine_artifact_build (engine_id, status);

insert into search_engine_definition (
    engine_id,
    display_name,
    enabled,
    admin_selectable,
    default_engine,
    required_artifact_count
) values ('v1', 'Search V1', true, true, true, 0);

alter table chart_search_request
    add column search_engine_id varchar(80) not null default 'v1';

alter table chart_search_request
    add constraint fk_chart_search_request_engine
        foreign key (search_engine_id) references search_engine_definition(engine_id);

comment on table search_engine_definition is
    'Deployment-safe registry for request-selectable search engines.';
comment on table search_engine_artifact_build is
    'Generic lifecycle state for engine-owned artifacts; engine-specific schemas remain separate.';
