package dev.kerbline.server.positions;

import java.time.Duration;
import java.util.Map;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration(proxyBeanMethods = false)
class PositionConfiguration {

    static final String TOPIC = "positions";

    @Bean
    NewTopic positionTopic(PositionSettings settings) {
        // Kafka deletes whole segments, and never the one that is written to. So they have to be short.
        long segment = Math.min(settings.keep().toMillis(), Duration.ofHours(1).toMillis());
        return TopicBuilder.name(TOPIC)
                .partitions(settings.partitions())
                .replicas(settings.replication())
                .configs(Map.of(
                        TopicConfig.RETENTION_MS_CONFIG,
                        Long.toString(settings.keep().toMillis()),
                        TopicConfig.SEGMENT_MS_CONFIG,
                        Long.toString(segment)))
                .build();
    }

    /** A shorter time in the settings also counts for a topic that is there already. */
    @Bean
    static BeanPostProcessor topicsFollowTheSettings() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                if (bean instanceof KafkaAdmin admin) {
                    admin.setModifyTopicConfigs(true);
                }
                return bean;
            }
        };
    }

    /** Tries again until Redis is back. Meanwhile the readings wait in Kafka. */
    @Bean
    CommonErrorHandler tryAgainForever() {
        ExponentialBackOff wait = new ExponentialBackOff(200, 2);
        wait.setMaxInterval(5_000);
        return new DefaultErrorHandler(wait);
    }

    @Bean
    RedisMessageListenerContainer news(RedisConnectionFactory redis, Whereabouts whereabouts) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(redis);
        container.addMessageListener(whereabouts, new ChannelTopic(TrackStore.CHANNEL));
        return container;
    }
}
