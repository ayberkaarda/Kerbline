create table api_key (
    id         text primary key check (id ~ '^key_[0-9a-f]{16}$'),
    name       text        not null check (length(name) between 1 and 100),
    role       text        not null check (role in ('READER', 'SHOP', 'GATEWAY', 'DISPATCHER', 'ADMIN')),
    hash       bytea       not null unique check (length(hash) = 32),
    created_at timestamptz not null default now(),
    revoked_at timestamptz
);

create table courier (
    id            text primary key check (id ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,39}$'),
    vehicle       text        not null check (vehicle in ('BIKE', 'SCOOTER', 'CAR')),
    capacity      int         not null check (capacity between 1 and 100),
    -- Null if the courier is not on duty.
    shift_ends_at timestamptz,
    -- Changes with every change of the route or the shift, so that a plan for an older one is refused.
    version       bigint      not null default 1,
    created_at    timestamptz not null default now(),
    unique (id, capacity)
);

create table delivery_order (
    id                bigint generated always as identity (start with 4001) primary key,
    -- Chosen by the shop. The same reference again is the same order.
    reference         text             not null unique check (length(reference) between 1 and 100),
    state             text             not null default 'PLACED'
        check (state in ('PLACED', 'ASSIGNED', 'PICKED_UP', 'DELIVERED', 'CANCELLED')),
    pickup_name       text             not null check (length(pickup_name) between 1 and 200),
    pickup_latitude   double precision not null check (pickup_latitude between -90 and 90),
    pickup_longitude  double precision not null check (pickup_longitude between -180 and 180),
    dropoff_name      text             not null check (length(dropoff_name) between 1 and 200),
    dropoff_latitude  double precision not null check (dropoff_latitude between -90 and 90),
    dropoff_longitude double precision not null check (dropoff_longitude between -180 and 180),
    size              int              not null check (size between 1 and 100),
    ready_at          timestamptz      not null,
    due_from          timestamptz      not null,
    due_until         timestamptz      not null,
    placed_at         timestamptz      not null default now(),
    picked_up_at      timestamptz,
    delivered_at      timestamptz,
    cancelled_at      timestamptz,
    check (due_from <= due_until and ready_at < due_until),
    check ((picked_up_at is not null) = (state in ('PICKED_UP', 'DELIVERED'))),
    check ((delivered_at is not null) = (state = 'DELIVERED')),
    check ((cancelled_at is not null) = (state = 'CANCELLED'))
);
create index delivery_order_open on delivery_order (due_until, id) where state = 'PLACED';

-- Who has an order, and who had it before. A row ends and never comes back.
create table assignment (
    id         bigint generated always as identity primary key,
    order_id   bigint      not null references delivery_order,
    courier_id text        not null references courier,
    -- The strategy that chose the courier, or the name of a key.
    made_by    text        not null check (length(made_by) between 1 and 100),
    made_at    timestamptz not null default now(),
    ended_at   timestamptz,
    ending     text check (ending in ('DELIVERED', 'CANCELLED', 'SHIFT_ENDED')),
    check ((ended_at is null) = (ending is null))
);
-- An order has at most one courier.
create unique index assignment_one_courier on assignment (order_id) where ended_at is null;
create index assignment_of_courier on assignment (courier_id) where ended_at is null;
create index assignment_of_order on assignment (order_id, id);

-- What a courier still has to do, in order.
create table route_stop (
    courier_id text not null,
    seq        int  not null check (seq >= 1),
    order_id   bigint not null references delivery_order,
    kind       text not null check (kind in ('PICKUP', 'DROPOFF')),
    -- Units on board after the stop.
    load_after int  not null check (load_after >= 0),
    capacity   int  not null,
    primary key (courier_id, seq),
    unique (order_id, kind),
    foreign key (courier_id, capacity) references courier (id, capacity),
    -- Nobody carries more than what fits.
    check (load_after <= capacity)
);

-- The conditions above see one row each. These functions look at a whole route and at a whole order when a transaction
-- ends, whoever wrote the rows. The row of the courier is locked, so two transactions cannot look past each other.
create function check_route(checked text) returns void language plpgsql as $$
declare
    stop  record;
    load  int;
    bag   bigint[];
begin
    perform from courier where id = checked for update;
    select coalesce(sum(o.size), 0), coalesce(array_agg(o.id), '{}') into load, bag
    from assignment a join delivery_order o on o.id = a.order_id
    where a.courier_id = checked and a.ended_at is null and o.state = 'PICKED_UP';

    for stop in
        select s.seq, s.kind, s.load_after, s.order_id, o.size, o.state, a.id as assigned
        from route_stop s
        join delivery_order o on o.id = s.order_id
        left join assignment a on a.order_id = s.order_id and a.courier_id = s.courier_id and a.ended_at is null
        where s.courier_id = checked
        order by s.seq
    loop
        if stop.assigned is null then
            raise exception 'order % is on the route of % but belongs to somebody else', stop.order_id, checked
                using errcode = 'check_violation', constraint = 'route_is_possible';
        end if;
        if stop.kind = 'PICKUP' then
            if stop.state <> 'ASSIGNED' then
                raise exception 'order % is picked up twice', stop.order_id
                    using errcode = 'check_violation', constraint = 'route_is_possible';
            end if;
            bag := bag || stop.order_id;
            load := load + stop.size;
        else
            if not stop.order_id = any (bag) then
                raise exception 'order % is dropped before it is picked up', stop.order_id
                    using errcode = 'check_violation', constraint = 'route_is_possible';
            end if;
            bag := array_remove(bag, stop.order_id);
            load := load - stop.size;
        end if;
        if load <> stop.load_after then
            raise exception 'after stop % courier % has % units and not %', stop.seq, checked, load, stop.load_after
                using errcode = 'check_violation', constraint = 'route_is_possible';
        end if;
    end loop;

    if cardinality(bag) > 0 or exists (
        select from assignment a join delivery_order o on o.id = a.order_id
        where a.courier_id = checked and a.ended_at is null and o.state = 'ASSIGNED'
          and not exists (select from route_stop s where s.order_id = a.order_id and s.courier_id = checked)
    ) then
        raise exception 'courier % has orders that the route forgets', checked
            using errcode = 'check_violation', constraint = 'route_is_possible';
    end if;
end $$;

create function check_order(checked bigint) returns void language plpgsql as $$
begin
    if exists (
        select from delivery_order o
        where o.id = checked and (o.state in ('ASSIGNED', 'PICKED_UP')) <> exists (
            select from assignment a where a.order_id = o.id and a.ended_at is null)
    ) then
        raise exception 'the state of order % does not fit its assignment', checked
            using errcode = 'check_violation', constraint = 'order_has_its_courier';
    end if;
end $$;

create function route_stop_changed() returns trigger language plpgsql as $$
begin
    perform check_route(coalesce(new.courier_id, old.courier_id));
    return null;
end $$;

create function assignment_changed() returns trigger language plpgsql as $$
begin
    perform check_route(new.courier_id);
    perform check_order(new.order_id);
    return null;
end $$;

create function order_changed() returns trigger language plpgsql as $$
begin
    perform check_order(new.id);
    perform check_route(a.courier_id) from assignment a where a.order_id = new.id and a.ended_at is null;
    return null;
end $$;

create constraint trigger route_is_possible after insert or update or delete on route_stop
    deferrable initially deferred for each row execute function route_stop_changed();
create constraint trigger route_is_possible after insert or update on assignment
    deferrable initially deferred for each row execute function assignment_changed();
create constraint trigger order_has_its_courier after insert or update of state, size on delivery_order
    deferrable initially deferred for each row execute function order_changed();

grant select, insert, update on api_key, courier, delivery_order, assignment to ${app_role};
grant select, insert, delete on route_stop to ${app_role};
