create index idx_community_post_author_order
    on community_post (author_id, created_at desc, id desc);

create index idx_community_comment_author_order
    on community_comment (author_id, created_at desc, id desc);

create index idx_community_post_reaction_user_order
    on community_post_reaction (user_id, reaction_type, updated_at desc, id desc);

create index idx_community_comment_reaction_user_order
    on community_comment_reaction (user_id, reaction_type, updated_at desc, id desc);
