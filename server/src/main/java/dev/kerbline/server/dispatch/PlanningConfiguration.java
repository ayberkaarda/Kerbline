package dev.kerbline.server.dispatch;

import dev.kerbline.planning.NearestCourier;
import dev.kerbline.planning.StraightLine;
import dev.kerbline.planning.Strategy;
import dev.kerbline.planning.TravelTimes;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class PlanningConfiguration {

    @Bean
    TravelTimes travelTimes() {
        return new StraightLine();
    }

    @Bean
    Strategy strategy(PlanningSettings settings) {
        List<Strategy> known = List.of(new NearestCourier());
        return known.stream()
                .filter(strategy -> strategy.name().equals(settings.strategy()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("There is no strategy '%s', but %s"
                        .formatted(
                                settings.strategy(),
                                known.stream().map(Strategy::name).toList())));
    }
}
