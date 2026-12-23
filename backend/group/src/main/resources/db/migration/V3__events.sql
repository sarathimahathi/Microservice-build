alter table members add column membership uuid not null default gen_random_uuid();
create table outbox (
    id bigserial primary key,
    kind text not null,
    gid uuid,
    uid text,
    membership uuid,
    created_at timestamptz not null default now(),
    sent_at timestamptz
);
create index pending_events on outbox(id) where sent_at is null;

-- These inserts participate in the transaction that changed the original row.
-- No token, DOB, contact information or coordinates enter Kafka.
create function record_event() returns trigger language plpgsql as $$
begin
    if tg_table_name = 'profiles' then
        insert into outbox(kind,uid) values (
            case when tg_op='INSERT' then 'Registered'
                 when new.blocked then 'Suspended' else 'ProfileUpdated' end, new.uid);
    elsif tg_table_name = 'circles' then
        insert into outbox(kind,gid,uid) values (
            case when tg_op='INSERT' then 'GroupCreated'
                 when new.owner<>old.owner then 'OwnerTransferred'
                 when new.disabled then 'GroupDisabled' else 'GroupUpdated' end, new.id,new.owner);
    elsif tg_table_name = 'members' then
        if tg_op='DELETE' then
            insert into outbox(kind,gid,uid,membership) values ('MemberRemoved',old.gid,old.uid,old.membership);
        else
            insert into outbox(kind,gid,uid,membership) values ('MemberJoined',new.gid,new.uid,new.membership);
        end if;
    else
        insert into outbox(kind,gid,uid) values ('InvitationSent',new.gid,new.recipient);
    end if;
    return null;
end $$;
create trigger identity_event after insert or update on profiles for each row execute function record_event();
create trigger group_event after insert or update on circles for each row execute function record_event();
create trigger member_event after insert or delete on members for each row execute function record_event();
create trigger invite_event after insert on invitations for each row execute function record_event();
