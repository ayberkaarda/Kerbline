package dev.kerbline.server.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.kerbline.domain.Point;
import dev.kerbline.geo.StraightLine;
import dev.kerbline.planning.Budget;
import dev.kerbline.planning.NearestCourier;
import dev.kerbline.server.Api;
import dev.kerbline.server.City;
import dev.kerbline.server.Infrastructure;
import dev.kerbline.server.IntegrationTest;
import dev.kerbline.server.zones.Leases;
import dev.kerbline.server.zones.Leases.Held;
import dev.kerbline.server.zones.TestLeases;
import dev.kerbline.server.zones.Zone;
import java.time.Duration;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Instances that share the city, leave, die, and come back too late. */
@IntegrationTest
class ZoneTest {

    @Autowired
    Api api;

    @Autowired
    City city;

    @Autowired
    Planner planner;

    @Autowired
    SnapshotReader snapshots;

    @Autowired
    DispatchService dispatch;

    @Autowired
    TestLeases instances;

    @Autowired
    Infrastructure.TestClock clock;

    private final JdbcClient database = Infrastructure.superuser();

    @BeforeEach
    void clear() {
        city.clear();
    }

    private void zones(int count) {
        database.sql("insert into zone (id) select '1705:' || n from generate_series(1, :count) n")
                .param("count", count)
                .update();
    }

    /** What the database shows of an instance that was killed, once its time is over. */
    private void die(Held held) {
        database.sql("update zone set held_until = clock_timestamp() - interval '1 ms' where holder = :id")
                .param("id", held.instance())
                .update();
        database.sql("update instance set alive_until = clock_timestamp() - interval '1 ms' where id = :id")
                .param("id", held.instance())
                .update();
    }

    @Test
    void theProgramAndTheDatabaseAgreeAboutZones() {
        Random random = new Random(5);
        for (int i = 0; i < 300; i++) {
            Point place = new Point(random.nextDouble(-85, 85), random.nextDouble(-180, 180));
            Zone zone = Zone.of(database.sql("select zone_of(:latitude, :longitude)")
                    .param("latitude", place.latitude())
                    .param("longitude", place.longitude())
                    .query(String.class)
                    .single());
            assertThat(zone.metersTo(place)).as("%s in %s", place, zone).isLessThan(0.01);
            double width = new Point(zone.south(), zone.west()).metersTo(new Point(zone.south(), zone.east()));
            assertThat(width).isBetween(2_900.0, 3_120.0);
        }
    }

    @Test
    void instancesShareTheZonesEvenly() {
        zones(7);
        Leases first = instances.another();
        Leases second = instances.another();
        Leases third = instances.another();
        assertThat(first.renew().zones()).hasSize(7);
        // The new ones get something as soon as the first one has given it back.
        assertThat(second.renew().zones()).isEmpty();
        assertThat(third.renew().zones()).isEmpty();
        assertThat(first.renew().zones()).hasSize(3);
        assertThat(second.renew().zones()).hasSize(3);
        assertThat(third.renew().zones()).hasSize(1);
        // And then nothing moves any more.
        Held before = first.renew();
        second.renew();
        third.renew();
        assertThat(first.renew()).isEqualTo(before);

        second.leave();
        assertThat(third.renew().zones()).hasSize(4);
        assertThat(second.renew().zones()).as("who has left does not come back").isEmpty();
    }

    @Test
    void theZonesOfTheDeadGoToTheLiving() {
        zones(4);
        Leases first = instances.another();
        Leases second = instances.another();
        Held had = first.renew();
        assertThat(second.renew().zones()).isEmpty();
        die(had);
        Held now = second.renew();
        assertThat(now.zones()).isEqualTo(had.zones());
        had.epochs().forEach((zone, epoch) -> assertThat(now.epochs().get(zone)).isGreaterThan(epoch));
    }

    @Test
    void whoWasTakenForDeadCannotStoreAPlan() {
        String courier = city.courier(6, 46.049);
        long order = city.place(2);
        Held had = instances.another().renew();
        var snapshot = snapshots.read(had.zones());
        var plan = new NearestCourier()
                .plan(snapshot, new StraightLine(), Budget.of(1, 1))
                .routes()
                .getFirst();
        die(had);
        instances.another().renew();
        assertThat(dispatch.offer(plan, "test", Map.of(), had)).isEmpty();
        assertThat(city.order(order).text("state")).isEqualTo("PLACED");

        Leases third = instances.another();
        database.sql("update zone set held_until = clock_timestamp()").update();
        database.sql("delete from instance").update();
        assertThat(dispatch.offer(plan, "test", Map.of(), third.renew())).containsExactly(order);
        assertThat(city.offer(courier).isNull()).isFalse();
    }

    @Test
    void anInstanceLeavesTheOrdersOfOthersAlone() {
        city.courier(6, 46.049);
        city.place(2);
        instances.another().renew();
        assertThat(planner.run()).isEqualTo(new Planner.Round(0, 0));
    }

    @Test
    void aCourierBeyondTheBorderHelpsAndOneFarAwayOnlyWhenNobodyElseDoes() {
        // The zone of the shop begins at 46.035.
        String far = city.courier(6, 46.000);
        long order = city.place(2);
        assertThat(planner.run()).isEqualTo(new Planner.Round(0, 0));
        String near = city.courier(6, 46.030);
        planner.run();
        assertThat(city.order(order).text("courierId")).isEqualTo(near);
        api.admin()
                .post("/v1/offers/" + city.offer(near).path("id").asLong() + "/reject", Map.of("courierId", near))
                .expect(200);

        assertThat(planner.run()).isEqualTo(new Planner.Round(0, 0));
        clock.forward(Duration.ofMinutes(4));
        city.see(far, 46.000);
        await().until(() -> {
            planner.run();
            return far.equals(city.order(order).text("courierId"));
        });
    }

    @Test
    void everybodyCanSeeWhoPlansWhat() {
        city.place(2);
        Held held = instances.another().renew();
        var zone = api.admin().get("/v1/zones").expect(200).body().path("items").path(0);
        assertThat(zone.path("instance").asString()).isEqualTo(held.instance());
        assertThat(zone.path("waiting").asInt()).isEqualTo(1);
        assertThat(zone.path("south").asDouble()).isLessThan(46.050);
    }
}
