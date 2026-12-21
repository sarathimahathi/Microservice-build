create table calls (
    gid uuid primary key,
    room uuid unique not null,
    host text not null,
    video boolean not null,
    ends timestamptz not null
);

create table call_events (
    id bigserial primary key,
    gid uuid not null,
    payload text not null
);
