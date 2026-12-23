create table profiles(uid text primary key, name text not null, dob date not null, scope text default 'global', blocked boolean default false, email text, phone text);
create unique index verified_numbers on profiles(phone) where phone<>'';
create table policies(scope text primary key, settings text not null);
alter table circles add column disabled boolean default false;
alter table circles add column scope text default 'global';
create table reports(id bigserial primary key,gid uuid references circles, author text, reason text, resolved boolean default false);
create table invitations(id uuid primary key,gid uuid references circles, recipient text references profiles, unique(gid,recipient));
