create table posts (
 id bigserial primary key, gid uuid not null, author text not null, name text not null,
 kind text not null, body text not null, detail text not null, created timestamptz default now()
);
create index timeline on posts(gid,id);
create table votes (post bigint references posts, uid text, answer text, primary key(post,uid));
