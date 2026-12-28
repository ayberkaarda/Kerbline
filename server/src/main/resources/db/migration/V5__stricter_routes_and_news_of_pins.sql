-- The load before the first stop also has to fit. Otherwise the same as in V2.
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
    if load > (select capacity from courier where id = checked) then
        raise exception 'courier % has % units on board, and they do not fit', checked, load
            using errcode = 'check_violation', constraint = 'route_is_possible';
    end if;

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

-- If an assignment is given to another order or courier, the ones from before are looked at too.
create or replace function assignment_changed() returns trigger language plpgsql as $$
begin
    perform check_route(new.courier_id);
    perform check_order(new.order_id);
    if tg_op = 'UPDATE' and old.courier_id <> new.courier_id then
        perform check_route(old.courier_id);
    end if;
    if tg_op = 'UPDATE' and old.order_id <> new.order_id then
        perform check_order(old.order_id);
    end if;
    return null;
end $$;

-- A pin changes how an order looks, but not its row.
create function tell_pin() returns trigger language plpgsql as $$
begin
    perform pg_notify('kerbline', 'order:' || new.order_id);
    return null;
end $$;
create trigger tell_pin after update of pinned on assignment
    for each row when (old.pinned is distinct from new.pinned) execute function tell_pin();
