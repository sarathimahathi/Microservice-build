-- A group owner must not be able to erase moderation reports.
alter table reports drop constraint reports_gid_fkey;
alter table reports add constraint reports_gid_fkey foreign key (gid) references circles(id) on delete set null;
