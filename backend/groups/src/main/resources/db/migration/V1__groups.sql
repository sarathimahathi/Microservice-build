create table rules (id int primary key, capacity int not null, expenses boolean not null, events boolean not null, pins boolean not null);
insert into rules values (1, 20, true, true, true);
create table circles (id uuid primary key, name text not null, owner text not null, invite uuid unique not null);
create table members (gid uuid references circles, uid text, name text not null, primary key(gid,uid));
