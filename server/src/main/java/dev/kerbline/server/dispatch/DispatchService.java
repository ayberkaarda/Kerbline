package dev.kerbline.server.dispatch;

import dev.kerbline.domain.OrderState;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Stop;
import dev.kerbline.planning.Plan;
import dev.kerbline.server.dispatch.RouteStore.Ending;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * Everything that changes who has an order or what a courier does next. Each change locks the courier first and orders
 * after it, so two changes never wait for each other.
 */
@Service
class DispatchService {

    private final CourierStore couriers;
    private final RouteStore routes;
    private final OrderStore orders;
    private final Clock clock;

    DispatchService(CourierStore couriers, RouteStore routes, OrderStore orders, Clock clock) {
        this.couriers = couriers;
        this.routes = routes;
        this.orders = orders;
        this.clock = clock;
    }

    /**
     * Stores what a planning round came to for one courier. Orders that somebody else has by now, or that were
     * cancelled, are left out. If the courier has changed, nothing is stored.
     *
     * @return the orders that the courier has now
     */
    @Transactional
    List<Long> store(Plan.NewRoute plan, String madeBy) {
        if (couriers.change(plan.courierId(), plan.version(), clock.instant()).isEmpty()) {
            return List.of();
        }
        Route route = plan.route();
        List<Long> stored = new ArrayList<>();
        for (long order : plan.orders().stream().sorted().toList()) {
            if (orders.change(order, OrderState.PLACED, OrderState.ASSIGNED)) {
                routes.assign(order, plan.courierId(), madeBy);
                stored.add(order);
            } else {
                route = route.without(order);
            }
        }
        if (stored.isEmpty()) {
            // Not even the version of the courier has changed.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return List.of();
        }
        routes.replace(plan.courierId(), route);
        return List.copyOf(stored);
    }

    /** The courier has the order on board. The same report again changes nothing. */
    @Transactional
    void pickedUp(long order, String courier) {
        CourierRow row = courier(couriers.change(courier), courier);
        if (state(order, courier) == OrderState.PICKED_UP) {
            return;
        }
        Route after;
        try {
            after = routes.of(row).afterPickup(order);
        } catch (Route.ImpossibleRoute e) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "does_not_fit",
                    "Courier %s cannot take order %d now: %s.".formatted(courier, order, e.getMessage()));
        }
        move(order, OrderState.ASSIGNED, OrderState.PICKED_UP);
        routes.replace(courier, after);
    }

    /** The recipient has the order. The same report again changes nothing. */
    @Transactional
    void delivered(long order, String courier) {
        CourierRow row = courier(couriers.change(courier), courier);
        if (state(order, courier) == OrderState.DELIVERED) {
            return;
        }
        Route after = routes.of(row).without(order);
        move(order, OrderState.PICKED_UP, OrderState.DELIVERED);
        routes.end(order, Ending.DELIVERED);
        routes.replace(courier, after);
    }

    /**
     * The shop takes the order back, which is possible until a courier has it on board.
     *
     * @return false if somebody else got the order in this moment. Then nothing is changed, and the caller asks again
     */
    @Transactional
    boolean cancel(long order) {
        // The courier has to be locked before the order, but only the order knows who that is.
        String courier = routes.courierOf(order).orElse(null);
        CourierRow row = courier == null ? null : couriers.change(courier).orElseThrow();
        OrderState state = orders.lock(order).orElseThrow(() -> ApiException.notFound("order", order));
        if (state == OrderState.CANCELLED) {
            return true;
        }
        if (!state.canBecome(OrderState.CANCELLED)) {
            throw refused(order, state, OrderState.CANCELLED);
        }
        if (!Objects.equals(courier, routes.courierOf(order).orElse(null))) {
            return false;
        }
        move(order, state, OrderState.CANCELLED);
        if (row != null) {
            Route after = routes.of(row).without(order);
            routes.end(order, Ending.CANCELLED);
            routes.replace(courier, after);
        }
        return true;
    }

    @Transactional
    void startShift(String courier, Instant endsAt) {
        courier(couriers.change(courier), courier);
        couriers.setShift(courier, endsAt);
    }

    /** What the courier has not fetched yet goes back to the ones without a courier. */
    @Transactional
    void endShift(String courier) {
        CourierRow row = courier(couriers.change(courier), courier);
        List<Stop> stops = routes.of(row).stops();
        List<Long> waiting = stops.stream()
                .filter(stop -> stop.kind() == Stop.Kind.PICKUP)
                .map(stop -> stop.order().id())
                .sorted()
                .toList();
        if (stops.size() > 2 * waiting.size()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "orders_on_board",
                    "Courier %s has orders on board that nobody else can deliver.".formatted(courier));
        }
        for (long order : waiting) {
            move(order, OrderState.ASSIGNED, OrderState.PLACED);
            routes.end(order, Ending.SHIFT_ENDED);
        }
        routes.replace(courier, Route.empty(row.capacity()));
        couriers.setShift(courier, null);
    }

    private static CourierRow courier(Optional<CourierRow> row, String id) {
        return row.orElseThrow(() -> ApiException.notFound("courier", id));
    }

    /** The state of an order that this courier has, or has delivered. */
    private OrderState state(long order, String courier) {
        OrderState state = orders.lock(order).orElseThrow(() -> ApiException.notFound("order", order));
        String holder = orders.find(order).orElseThrow().courierId();
        if (!courier.equals(holder)) {
            throw new ApiException(
                    HttpStatus.CONFLICT, "not_yours", "Courier %s does not have order %d.".formatted(courier, order));
        }
        return state;
    }

    private void move(long order, OrderState from, OrderState to) {
        if (!orders.change(order, from, to)) {
            throw refused(order, orders.lock(order).orElseThrow(), to);
        }
    }

    private static ApiException refused(long order, OrderState state, OrderState to) {
        return new ApiException(
                HttpStatus.CONFLICT, "wrong_state", "Order %d is %s and cannot become %s.".formatted(order, state, to));
    }
}
