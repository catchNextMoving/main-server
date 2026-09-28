alter table trading_position_episode
    add column important boolean not null default false,
    add column hidden boolean not null default false;

create index idx_trading_episode_connection_visibility_time
    on trading_position_episode(connection_id, hidden, opened_at desc, id desc);

create index idx_trading_episode_connection_important_time
    on trading_position_episode(connection_id, opened_at desc, id desc)
    where important;
