package com.quasys.redis.config;

import com.quasys.redis.support.FakeRedisServer;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.resource.EpollProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import java.time.Duration;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * AC3, AC4: keepalive and TCP_USER_TIMEOUT defaults, environment overrides, and the single
 * startup WARN when native epoll is not available.
 */
@ExtendWith(OutputCaptureExtension.class)
class RedisSocketOptionsTest {

    private static final AutoConfigurations AUTO_CONFIGS = AutoConfigurations.of(
            ConfigurationPropertiesAutoConfiguration.class,
            SslAutoConfiguration.class,
            DataRedisAutoConfiguration.class);

    private final ApplicationContextRunner ymlRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AUTO_CONFIGS)
            .withUserConfiguration(RedisConfigurationProperties.class, RedisConfiguration.class)
            .withSystemProperties("REDIS_HOST=redis.test.example", "REDIS_SSL_ENABLED=false");

    private static SocketOptions socketOptions(AssertableApplicationContext context) {
        assertThat(context).hasNotFailed();
        return context.getBean(LettuceConnectionFactory.class).getClientConfiguration()
                .getClientOptions().orElseThrow().getSocketOptions();
    }

    private static void assertKeepAliveDefaults(SocketOptions options) {
        assertThat(options.getKeepAlive().isEnabled()).isTrue();
        assertThat(options.getKeepAlive().getIdle()).isEqualTo(Duration.ofSeconds(30));
        assertThat(options.getKeepAlive().getInterval()).isEqualTo(Duration.ofSeconds(10));
        assertThat(options.getKeepAlive().getCount()).isEqualTo(3);
    }

    @Test
    void socketDefaultsMatchSpec() {
        RedisConfigurationProperties.SocketProperties socket = new RedisConfigurationProperties().getSocket();
        assertThat(socket.getKeepAliveIdle()).isEqualTo(Duration.ofSeconds(30));
        assertThat(socket.getKeepAliveInterval()).isEqualTo(Duration.ofSeconds(10));
        assertThat(socket.getKeepAliveCount()).isEqualTo(3);
        assertThat(socket.getTcpUserTimeout()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void epollEnablesTcpUserTimeout() {
        SocketOptions options = RedisConfiguration.buildSocketOptions(
                new RedisConfigurationProperties().getSocket(), true);
        assertKeepAliveDefaults(options);
        assertThat(options.getTcpUserTimeout().isEnabled()).isTrue();
        assertThat(options.getTcpUserTimeout().getTcpUserTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(options.isTcpNoDelay()).isTrue();
        assertThat(options.getConnectTimeout()).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void withoutEpollTcpUserTimeoutIsDisabled() {
        SocketOptions options = RedisConfiguration.buildSocketOptions(
                new RedisConfigurationProperties().getSocket(), false);
        assertKeepAliveDefaults(options);
        assertThat(options.getTcpUserTimeout().isEnabled()).isFalse();
        assertThat(options.getTcpUserTimeout().getTcpUserTimeout()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void applicationYmlDefaultsReachTheClient() {
        ymlRunner.run(context -> {
            SocketOptions options = socketOptions(context);
            assertKeepAliveDefaults(options);
            assertThat(options.getTcpUserTimeout().getTcpUserTimeout()).isEqualTo(Duration.ofSeconds(30));
            assertThat(options.getTcpUserTimeout().isEnabled()).isEqualTo(EpollProvider.isAvailable());
        });
    }

    @Test
    void environmentOverridesSocketValues() {
        ymlRunner.withSystemProperties(
                        "REDIS_KEEPALIVE_IDLE=45s",
                        "REDIS_KEEPALIVE_INTERVAL=5s",
                        "REDIS_KEEPALIVE_COUNT=6",
                        "REDIS_TCP_USER_TIMEOUT=20s")
                .run(context -> {
                    SocketOptions options = socketOptions(context);
                    assertThat(options.getKeepAlive().getIdle()).isEqualTo(Duration.ofSeconds(45));
                    assertThat(options.getKeepAlive().getInterval()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(options.getKeepAlive().getCount()).isEqualTo(6);
                    assertThat(options.getTcpUserTimeout().getTcpUserTimeout()).isEqualTo(Duration.ofSeconds(20));
                });
    }

    @Test
    void logsExactlyOneTcpUserTimeoutWarnWithoutEpoll(CapturedOutput output) {
        assumeFalse(EpollProvider.isAvailable());
        try (FakeRedisServer server = FakeRedisServer.start()) {
            new ApplicationContextRunner()
                    .withConfiguration(AUTO_CONFIGS)
                    .withUserConfiguration(RedisConfigurationProperties.class, RedisConfiguration.class)
                    .withPropertyValues(
                            "spring.data.redis.host=127.0.0.1",
                            "spring.data.redis.port=" + server.port(),
                            "spring.data.redis.ssl.enabled=false",
                            "spring.data.redis.ssl.bundle=redis",
                            "spring.ssl.bundle.pem.redis.truststore.certificate=",
                            "spring.data.redis.protocol=RESP2",
                            "spring.data.redis.lettuce.pool.enabled=false")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
                        for (int i = 0; i < 2; i++) {
                            RedisConnection connection = factory.getConnection();
                            try {
                                assertThat(connection.ping()).isEqualTo("PONG");
                            } finally {
                                connection.close();
                            }
                        }
                    });
        }
        String[] lines = output.getAll().split("\\R");
        assertThat(Arrays.stream(lines).filter(line -> line.contains("TCP_USER_TIMEOUT is inactive"))).hasSize(1);
        assertThat(Arrays.stream(lines).filter(line -> line.contains("Cannot apply TCP User Timeout"))).isEmpty();
    }
}
