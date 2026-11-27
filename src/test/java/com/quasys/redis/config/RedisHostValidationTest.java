package com.quasys.redis.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisConnectionDetails;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.NestedExceptionUtils;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Startup must fail fast, naming REDIS_HOST, when no Redis endpoint is configured.
 * Runs fully offline: no connection is opened while the context starts.
 */
class RedisHostValidationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class,
                    SslAutoConfiguration.class,
                    DataRedisAutoConfiguration.class))
            .withUserConfiguration(RedisConfigurationProperties.class, RedisConfiguration.class);

    @Test
    void blankRedisHostFailsStartupNamingRedisHost() {
        runner.withSystemProperties("REDIS_HOST=").run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootCauseMessage(context.getStartupFailure())).contains("REDIS_HOST");
        });
    }

    @Test
    void whitespaceHostPropertyFailsStartup() {
        runner.withPropertyValues("spring.data.redis.host=   ").run(context -> {
            assertThat(context).hasFailed();
            assertThat(rootCauseMessage(context.getStartupFailure())).contains("REDIS_HOST");
        });
    }

    @Test
    void redisHostSetStartsContext() {
        runner.withSystemProperties("REDIS_HOST=redis.test.example").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(DataRedisConnectionDetails.class).getStandalone().getHost())
                    .isEqualTo("redis.test.example");
        });
    }

    private static String rootCauseMessage(Throwable failure) {
        Throwable root = NestedExceptionUtils.getMostSpecificCause(failure);
        return String.valueOf(root.getMessage());
    }
}
