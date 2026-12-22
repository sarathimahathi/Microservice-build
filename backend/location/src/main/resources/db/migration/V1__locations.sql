-- Live coordinates exist only in Redis. Membership changes on every rejoin.
create table sessions (
    membership uuid primary key,
    gid uuid not null,
    uid text not null,
    updated_at timestamptz not null default clock_timestamp(),
    expires_at timestamptz not null
);
create table pins (
    membership uuid primary key,
    gid uuid not null,
    uid text not null,
    lat double precision not null check (lat between -90 and 90),
    lng double precision not null check (lng between -180 and 180),
    updated_at timestamptz not null default clock_timestamp(),
    expires_at timestamptz not null
);
create index sessions_expiry on sessions(expires_at);
create index pins_expiry on pins(expires_at);
