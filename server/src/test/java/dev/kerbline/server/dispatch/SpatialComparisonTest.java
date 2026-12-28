package dev.kerbline.server.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import dev.kerbline.domain.Point;
import dev.kerbline.geo.GridIndex;
import dev.kerbline.server.Infrastructure;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** The own index against PostGIS: the same answers, and how long both take. ADR-0006 has the numbers. */
class SpatialComparisonTest {

    private static final int COURIERS = 10_000;
    private static final int QUESTIONS = 300;
    private static final int NEAREST = 8;

    @Test
    void bothFindTheSame() {
        Random random = new Random(5);
        List<Point> places = new ArrayList<>();
        for (int i = 0; i < COURIERS; i++) {
            places.add(somewhere(random));
        }
        long start = System.nanoTime();
        GridIndex<Integer> index = new GridIndex<>(500, 46);
        for (int i = 0; i < COURIERS; i++) {
            index.put(i, places.get(i));
        }
        double build = (System.nanoTime() - start) / 1e6;

        SingleConnectionDataSource connection = Infrastructure.superuserConnection();
        try {
            JdbcClient database = JdbcClient.create(connection);
            database.sql("create temporary table place (id int primary key, at geometry(point, 4326))")
                    .update();
            double[] latitudes = places.stream().mapToDouble(Point::latitude).toArray();
            double[] longitudes = places.stream().mapToDouble(Point::longitude).toArray();
            long loadStart = System.nanoTime();
            database.sql("""
                    insert into place
                    select n - 1, st_setsrid(st_makepoint(longitude, latitude), 4326)
                    from unnest(:latitudes::float8[], :longitudes::float8[]) with ordinality p (latitude, longitude, n)
                    """)
                    .param("latitudes", latitudes)
                    .param("longitudes", longitudes)
                    .update();
            database.sql("create index on place using gist ((at::geography))").update();
            database.sql("analyze place").update();
            double load = (System.nanoTime() - loadStart) / 1e6;

            Function<Point, List<Integer>> own =
                    from -> StreamSupport.stream(index.nearest(from).spliterator(), false)
                            .limit(NEAREST)
                            .map(GridIndex.Neighbour::key)
                            .toList();
            // PostGIS measures on the ellipsoid, so it gives some more, and the sphere decides.
            Function<Point, List<Integer>> postgis = from -> database.sql("""
                            select id from (
                                select id, at from place
                                order by at::geography <-> st_setsrid(st_makepoint(:longitude, :latitude), 4326)::geography
                                limit :more) near
                            order by st_distancesphere(at, st_setsrid(st_makepoint(:longitude, :latitude), 4326))
                            limit :count
                            """)
                    .param("longitude", from.longitude())
                    .param("latitude", from.latitude())
                    .param("more", NEAREST * 2)
                    .param("count", NEAREST)
                    .query(Integer.class)
                    .list();
            List<Point> questions = new ArrayList<>();
            for (int i = 0; i < QUESTIONS; i++) {
                questions.add(somewhere(random));
            }
            double[] ownMicros = new double[QUESTIONS];
            double[] postgisMicros = new double[QUESTIONS];
            for (int i = 0; i < QUESTIONS; i++) {
                Point question = questions.get(i);
                assertThat(own.apply(question)).isEqualTo(postgis.apply(question));
                ownMicros[i] = micros(own, question);
                postgisMicros[i] = micros(postgis, question);
            }
            System.out.printf(
                    "%d couriers: grid built in %.1f ms, table in %.1f ms; median for %d nearest: grid %.1f us,"
                            + " PostGIS %.0f us%n",
                    COURIERS, build, load, NEAREST, median(ownMicros), median(postgisMicros));
        } finally {
            connection.destroy();
        }
    }

    private static Point somewhere(Random random) {
        return new Point(46.02 + random.nextDouble() * 0.07, 14.45 + random.nextDouble() * 0.11);
    }

    private static double micros(Function<Point, List<Integer>> search, Point from) {
        long start = System.nanoTime();
        assertThat(search.apply(from)).hasSize(NEAREST);
        return (System.nanoTime() - start) / 1e3;
    }

    private static double median(double[] values) {
        return Arrays.stream(values)
                .sorted()
                .skip(values.length / 2)
                .findFirst()
                .orElseThrow();
    }
}
