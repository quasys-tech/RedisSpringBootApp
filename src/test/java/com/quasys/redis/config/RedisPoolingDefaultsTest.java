package com.quasys.redis.config;

import com.quasys.redis.controller.RedisDemoController;
import com.quasys.redis.service.ItemService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettucePoolingClientConfiguration;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AC8: connection pooling is off by default and turns on with {@code REDIS_POOL_ENABLED=true};
 * {@code /api/info} reports the pooling state.
 */
class RedisPoolingDefaultsTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class,
                    SslAutoConfiguration.class,
                    DataRedisAutoConfiguration.class))
            .withUserConfiguration(RedisConfigurationProperties.class, RedisConfiguration.class,
                    ItemService.class, RedisDemoController.class)
            .withSystemProperties("REDIS_HOST=redis.test.example", "REDIS_SSL_ENABLED=false");

    @SuppressWarnings("unchecked")
    private static Object reportedPooling(AssertableApplicationContext context) {
        Map<String, Object> info = context.getBean(RedisDemoController.class).getInfo().getBody();
        assertThat(info).isNotNull();
        return ((Map<String, Object>) info.get("client")).get("poolingEnabled");
    }

    @Test
    void poolingIsOffByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(LettuceConnectionFactory.class).getClientConfiguration())
                    .isNotInstanceOf(LettucePoolingClientConfiguration.class);
            assertThat(reportedPooling(context)).isEqualTo(false);
        });
    }

    @Test
    void poolingTurnsOnWithEnvironmentVariable() {
        runner.withSystemProperties("REDIS_POOL_ENABLED=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(LettuceConnectionFactory.class).getClientConfiguration())
                    .isInstanceOf(LettucePoolingClientConfiguration.class);
            assertThat(reportedPooling(context)).isEqualTo(true);
        });
    }
}
