-- V1: the one table everything else will hang off.
--
-- Conventions established here and followed by every later migration:
--   * UUID primary keys, assigned by the application (see com.ranko.shared.Ids)
--   * timestamptz for every instant, never `timestamp`
--   * explicit varchar lengths so Hibernate's ddl-auto=validate can actually verify them
--   * money will be BIGINT minor units (cents), never numeric/float — arrives in V2

create table users
(
    id           uuid         not null,
    email        varchar(320) not null,
    display_name varchar(100) not null,
    role         varchar(32)  not null,
    created_at   timestamptz  not null,

    constraint pk_users primary key (id),
    constraint ck_users_role check (role in ('BIDDER', 'ARTIST', 'ADMIN'))
);

-- Case-insensitive uniqueness: Alice@example.com and alice@example.com are one person.
create unique index ux_users_email_lower on users (lower(email));
