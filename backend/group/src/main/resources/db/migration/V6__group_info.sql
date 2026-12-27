alter table circles add column icon text, add column restricted boolean not null default false;
alter table members add column tag varchar(32) not null default '';
do $$
begin
    if exists(select from pg_roles where rolname='circle_chat') then
        grant select (owner,restricted) on circles to circle_chat;
    end if;
end $$;
