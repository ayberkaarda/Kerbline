-- An order that is offered is reserved for a courier. It is on the route already, so everything that V1 guarantees also
-- counts for it: nobody else can get it, and it fits.
alter table delivery_order drop constraint delivery_order_state_check;
alter table delivery_order add constraint delivery_order_state_check
    check (state in ('PLACED', 'OFFERED', 'ASSIGNED', 'PICKED_UP', 'DELIVERED', 'CANCELLED'));

create table offer (
    id         bigint generated always as identity primary key,
    courier_id text        not null references courier,
    made_at    timestamptz not null default clock_timestamp(),
    expires_at timestamptz not null,
    closed_at  timestamptz,
    answer     text check (answer in ('ACCEPTED', 'REJECTED', 'EXPIRED', 'WITHDRAWN')),
    unique (id, courier_id),
    check (expires_at > made_at),
    check ((closed_at is null) = (answer is null))
);
-- One question at a time.
create unique index offer_one_question on offer (courier_id) where closed_at is null;
create index offer_open on offer (expires_at) where closed_at is null;

alter table assignment
    add column offer_id bigint,
    -- Nobody but a dispatcher takes it away.
    add column pinned boolean not null default false,
    -- What the courier said when the assignment ended.
    add column note text check (length(note) between 1 and 500),
    -- The couriers that were compared, as the plan saw them.
    add column candidates jsonb,
    add foreign key (offer_id, courier_id) references offer (id, courier_id),
    drop constraint assignment_ending_check,
    add constraint assignment_ending_check check (ending in ('DELIVERED', 'CANCELLED', 'SHIFT_ENDED', 'REJECTED',
        'EXPIRED', 'GIVEN_BACK', 'COURIER_LOST', 'FELL_BEHIND', 'UNASSIGNED'));
create index assignment_of_offer on assignment (offer_id) where offer_id is not null;

-- What people did, and why.
create table intervention (
    id         bigint generated always as identity primary key,
    order_id   bigint      not null references delivery_order,
    courier_id text        not null references courier,
    action     text        not null check (action in ('ASSIGN', 'UNASSIGN', 'PIN', 'UNPIN')),
    reason     text        not null check (length(reason) between 1 and 500),
    made_by    text        not null check (length(made_by) between 1 and 100),
    made_at    timestamptz not null default clock_timestamp()
);
create index intervention_of_order on intervention (order_id, id);

create or replace function check_route(checked text) returns void language plpgsql as $$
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
            if stop.state not in ('OFFERED', 'ASSIGNED') then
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
        where a.courier_id = checked and a.ended_at is null and o.state in ('OFFERED', 'ASSIGNED')
          and not exists (select from route_stop s where s.order_id = a.order_id and s.courier_id = checked)
    ) then
        raise exception 'courier % has orders that the route forgets', checked
            using errcode = 'check_violation', constraint = 'route_is_possible';
    end if;
end $$;

-- An order is offered as long as its courier has not answered, and somebody has it until it is over.
create or replace function check_order(checked bigint) returns void language plpgsql as $$
begin
    if exists (
        select from delivery_order o
        left join assignment a on a.order_id = o.id and a.ended_at is null
        left join offer f on f.id = a.offer_id
        where o.id = checked
          and o.state <> case
              when a.id is not null and f.closed_at is null and f.id is not null then 'OFFERED'
              when a.id is not null and o.state in ('ASSIGNED', 'PICKED_UP') then o.state
              when a.id is null and o.state in ('PLACED', 'DELIVERED', 'CANCELLED') then o.state
              else 'WRONG' end
    ) then
        raise exception 'the state of order % does not fit its assignment', checked
            using errcode = 'check_violation', constraint = 'order_has_its_courier';
    end if;
end $$;

create function offer_changed() returns trigger language plpgsql as $$
begin
    perform check_order(a.order_id) from assignment a where a.offer_id = new.id;
    -- An open question without an order would block the courier.
    if new.closed_at is null and not exists (
        select from offer f join assignment a on a.offer_id = f.id and a.ended_at is null
        where f.id = new.id)
        and exists (select from offer f where f.id = new.id and f.closed_at is null) then
        raise exception 'offer % is about nothing', new.id
            using errcode = 'check_violation', constraint = 'offer_has_orders';
    end if;
    return null;
end $$;
create constraint trigger offer_has_orders after insert or update on offer
    deferrable initially deferred for each row execute function offer_changed();

-- Tells all instances what is new. PostgreSQL sends it when the transaction is committed, in the order of the commits,
-- and only once for each text.
create function tell() returns trigger language plpgsql as $$
begin
    perform pg_notify('kerbline', tg_argv[0] || ':' || new.id);
    return null;
end $$;
create trigger tell after insert or update on delivery_order for each row execute function tell('order');
create trigger tell after insert or update on courier for each row execute function tell('courier');

grant select, insert, update on offer to ${app_role};
grant select, insert on intervention to ${app_role};

-- now() is when a transaction began. One that had to wait for another would write that it was first.
alter table assignment alter column made_at set default clock_timestamp();
