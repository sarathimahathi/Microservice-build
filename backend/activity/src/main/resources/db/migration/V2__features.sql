create table ledger(id bigserial primary key,gid uuid,uid text,name text,amount bigint not null);
create index balances on ledger(gid);
create table images(id uuid primary key,gid uuid,bytes bigint,created timestamptz default now());
create table calls(gid uuid primary key,room uuid,ends timestamptz,started timestamptz default now(),video boolean,host text);
create table reminders(post bigint primary key,gid uuid,due timestamptz);
create table outbox(id bigserial primary key,gid uuid,kind text);
