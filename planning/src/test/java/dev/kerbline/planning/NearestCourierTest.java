package dev.kerbline.planning;

import static org.assertj.core.api.Assertions.assertThat;

import dev.kerbline.domain.Order;
import dev.kerbline.domain.Point;
import dev.kerbline.domain.Route;
import dev.kerbline.domain.Vehicle;
import dev.kerbline.geo.StraightLine;
import dev.kerbline.planning.Snapshot.Courier;
import dev.kerbline.planning.Snapshot.OpenOrder;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class NearestCourierTest {

    private static final Instant NOW = Instant.parse("2026-12-28T12:00:00Z");
    private static final Point SHOP = new Point(46.050, 14.500);
    private static final Point HOME = new Point(46.060, 14.500);

    private final StraightLine travel = new StraightLine();

    private static Order order(long id, int size, int minutes) {
        return new Order(id, SHOP, HOME, size, NOW, NOW, NOW.plus(Duration.ofMinutes(minutes)));
    }

    private static Courier courier(String id, double latitude, int capacity, Order... route) {
        Route all = Route.empty(capacity);
        for (Order order : route) {
            all = all.with(order);
        }
        return new Courier(id, 7, Vehicle.SCOOTER, new Point(latitude, 14.5), NOW.plus(Duration.ofHours(4)), all);
    }

    private Plan plan(List<OpenOrder> orders, Courier... couriers) {
        return new NearestCourier().plan(new Snapshot(NOW, orders, List.of(couriers)), travel, Budget.of(1, 0));
    }

    private static OpenOrder open(Order order) {
        return new OpenOrder(order, false);
    }

    @Test
    void theNearestOneGetsIt() {
        Plan plan = plan(List.of(open(order(1, 2, 30))), courier("far", 46.03, 6), courier("near", 46.045, 6));

        assertThat(plan.routes()).singleElement().satisfies(route -> {
            assertThat(route.courierId()).isEqualTo("near");
            assertThat(route.version()).isEqualTo(7);
            assertThat(route.orders()).containsExactly(1L);
            assertThat(route.route().stops()).hasSize(2);
        });
    }

    @Test
    void theNextOneGetsItIfTheNearestCannotCarryOrKeepThePromise() {
        Courier small = courier("small", 46.050, 1);
        Courier busy = courier("busy", 46.049, 6, order(8, 1, 60), order(9, 1, 60));
        Plan plan = plan(List.of(open(order(1, 2, 15))), small, busy, courier("free", 46.045, 6));

        assertThat(plan.routes()).extracting(Plan.NewRoute::courierId).containsExactly("free");
    }

    @Test
    void anOrderThatNobodyCanBringInTimeWaitsUntilItMayBeLate() {
        Order hopeless = order(1, 2, 3);
        Courier courier = courier("only", 46.045, 6);

        assertThat(plan(List.of(open(hopeless)), courier).routes()).isEmpty();
        assertThat(plan(List.of(new OpenOrder(hopeless, true)), courier).routes())
                .singleElement()
                .satisfies(route -> assertThat(route.timetable().lateness()).isPositive());
    }

    @Test
    void ordersOfOneRoundKnowOfEachOther() {
        Plan plan = plan(List.of(open(order(1, 6, 60)), open(order(2, 6, 40))), courier("only", 46.045, 6));

        assertThat(plan.routes()).singleElement().satisfies(route -> {
            assertThat(route.orders()).containsExactly(2L, 1L);
            assertThat(route.route().loads()).containsExactly(6, 0, 6, 0);
        });
    }

    @Test
    void nobodyGetsAnOrderThatEndsAfterTheShift() {
        Courier tired = new Courier("tired", 1, Vehicle.CAR, SHOP, NOW.plus(Duration.ofMinutes(5)), Route.empty(12));
        assertThat(plan(List.of(open(order(1, 2, 30))), tired).routes()).isEmpty();
    }

    @Test
    void aTimetableWaitsForTheKitchenAndForTheRecipient() {
        Order order = new Order(1, SHOP, HOME, 1, NOW.plusSeconds(600), NOW.plusSeconds(3000), NOW.plusSeconds(3600));
        Timetable timetable = Timetable.of(Route.empty(4).with(order), Vehicle.BIKE, SHOP, NOW, travel);

        Timetable.Entry pickup = timetable.entries().getFirst();
        Timetable.Entry dropoff = timetable.entries().getLast();
        assertThat(pickup.waits()).isEqualTo(Duration.ofMinutes(10));
        assertThat(pickup.leavesAt()).isEqualTo(NOW.plusSeconds(720));
        assertThat(dropoff.beginsAt()).isEqualTo(NOW.plusSeconds(3000));
        assertThat(dropoff.spare()).isEqualTo(Duration.ofMinutes(10));
        assertThat(timetable.lateness()).isZero();
    }
}
