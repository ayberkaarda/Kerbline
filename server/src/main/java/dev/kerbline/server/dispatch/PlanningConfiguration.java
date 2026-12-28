package dev.kerbline.server.dispatch;

import dev.kerbline.geo.RoadMap;
import dev.kerbline.geo.RoadTimes;
import dev.kerbline.geo.StraightLine;
import dev.kerbline.geo.TravelTimes;
import dev.kerbline.planning.BatchedMatching;
import dev.kerbline.planning.InsertionSearch;
import dev.kerbline.planning.NearestCourier;
import dev.kerbline.planning.Strategy;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class PlanningConfiguration {

    @Bean
    TravelTimes travelTimes(PlanningSettings settings) throws IOException {
        if (settings.map() == null) {
            return new StraightLine();
        }
        try (InputStream file = settings.map().getInputStream()) {
            return new RoadTimes(RoadMap.read(file), settings.stops());
        }
    }

    @Bean
    Strategy strategy(PlanningSettings settings) {
        List<Strategy> known = List.of(new NearestCourier(), new BatchedMatching(), new InsertionSearch());
        return known.stream()
                .filter(strategy -> strategy.name().equals(settings.strategy()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There is no strategy '%s', but %s"
                        .formatted(
                                settings.strategy(),
                                known.stream().map(Strategy::name).toList())));
    }
}
