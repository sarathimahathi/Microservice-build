create user groups password 'local-groups';
create database groups owner groups;
revoke connect on database groups from public;
grant connect on database groups to groups;
create user identity password 'local-identity';
create database identity owner identity;
revoke connect on database identity from public;
grant connect on database identity to identity;
