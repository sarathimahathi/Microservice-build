alter table members add column archived boolean not null default false;

create table group_messages (
    id bigserial primary key,
    gid uuid not null references circles,
    sender text not null references profiles,
    body text not null check (length(body) between 1 and 2000),
    sent_at timestamptz not null default now()
);
create index message_history on group_messages(gid,id);
