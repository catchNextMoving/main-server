set local lock_timeout = '30s';

create table shedlock (
    name varchar(64) primary key,
    lock_until timestamptz not null,
    locked_at timestamptz not null,
    locked_by varchar(255) not null
);

alter table community_attachment_deletion_task
    add column status varchar(20) not null default 'PENDING',
    add column dead_at timestamptz,
    add constraint ck_community_attachment_deletion_task_status
        check (status in ('PENDING', 'DEAD')),
    add constraint ck_community_attachment_deletion_task_dead_at
        check ((status = 'PENDING' and dead_at is null) or (status = 'DEAD' and dead_at is not null));

drop index idx_community_attachment_deletion_task_ready;
create index idx_community_attachment_deletion_task_ready
    on community_attachment_deletion_task (next_attempt_at, id)
    where status = 'PENDING';
