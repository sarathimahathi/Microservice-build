create user identity password 'local-identity';
create database identity owner identity;
revoke connect on database identity from public;
grant connect on database identity to identity;
