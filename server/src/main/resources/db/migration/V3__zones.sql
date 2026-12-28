-- The zone of a place: a square of three kilometers, anywhere on earth. The program knows the way back, from the name of
-- a zone to its borders.
create function zone_of(latitude double precision, longitude double precision) returns text
    language sql immutable strict parallel safe
    return floor(latitude / 0.027)::int || ':'
        || floor(longitude * cos(radians((floor(latitude / 0.027) + 0.5) * 0.027)) / 0.027)::int;

-- An order belongs to the zone of its pickup, for good.
alter table delivery_order
    add column zone text not null generated always as (zone_of(pickup_latitude, pickup_longitude)) stored;
create index delivery_order_open_in_zone on delivery_order (zone, due_until) where state = 'PLACED';

-- The instances that plan. Whoever is not heard of in time is taken for dead.
create table instance (
    id         text primary key,
    alive_until timestamptz not null
);

-- Which instance plans a zone. The epoch grows whenever the holder changes, so an instance that was away finds out that
-- its plans are not wanted any more.
create table zone (
    id         text primary key,
    holder     text,
    epoch      bigint      not null default 0,
    held_until timestamptz not null default clock_timestamp()
);
insert into zone (id) select distinct zone from delivery_order;

create function add_zone() returns trigger language plpgsql as $$
begin
    insert into zone (id) values (new.zone) on conflict do nothing;
    return null;
end $$;
create trigger add_zone after insert on delivery_order for each row execute function add_zone();

grant select, insert, update, delete on instance to ${app_role};
grant select, insert, update on zone to ${app_role};
