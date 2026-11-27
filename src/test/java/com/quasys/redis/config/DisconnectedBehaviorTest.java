package com.quasys.redis.config;

import com.quasys.redis.controller.RedisDemoController;
import com.quasys.redis.model.Item;
import com.quasys.redis.service.ItemService;
import com.quasys.redis.support.FakeRedisServer;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.cluster.ClusterClientOptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * AC7, Behavior 8: while disconnected, commands are rejected at once instead of queued,
 * cache reads fall back to the source and {@code /api/health} answers 503 quickly.
 * Uses {@link FakeRedisServer}, so no Redis server is needed.
 */
@ExtendWith(OutputCaptureExtension.class)
class DisconnectedBehaviorTest {

    private FakeRedisServer server;

    @BeforeEach
    void startServer() {
        server = FakeRedisServer.start();
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        ConfigurationPropertiesAutoConfiguration.class,
                        SslAutoConfiguration.class,
                        DataRedisAutoConfiguration.class))
                .withUserConfiguration(RedisConfigurationProperties.class, RedisConfiguration.class,
                        CacheConfiguration.class, ItemService.class, RedisDemoController.class)
                .withPropertyValues(
                        "spring.data.redis.host=127.0.0.1",
                        "spring.data.redis.port=" + server.port(),
                        "spring.data.redis.ssl.enabled=false",
                        "spring.data.redis.ssl.bundle=redis",
                        "spring.ssl.bundle.pem.redis.truststore.certificate=",
                        "spring.data.redis.protocol=RESP2",
                        "spring.data.redis.timeout=5s",
                        "spring.data.redis.lettuce.pool.enabled=false",
                        "spring.data.redis.key-prefix=",
                        "spring.data.redis.cache-ttls.items=300");
    }

    /** Opens the shared connection, stops the server and waits until commands fail. */
    private void disconnect(LettuceConnectionFactory factory) {
        RedisConnection first = factory.getConnection();
        try {
            assertThat(first.ping()).isEqualTo("PONG");
        } finally {
            first.close();
        }
        server.close();
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).until(() -> {
            RedisConnection connection = factory.getConnection();
            try {
                connection.ping();
                return false;
            } catch (RuntimeException expected) {
                return true;
            } finally {
                connection.close();
            }
        });
    }

    @Test
    void clientOptionsRejectCommandsWhileDisconnected() {
        runner().run(context -> {
            ClientOptions options = context.getBean(LettuceConnectionFactory.class)
                    .getClientConfiguration().getClientOptions().orElseThrow();
            assertThat(options.getDisconnectedBehavior())
                    .isEqualTo(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
        });
        runner().withPropertyValues("spring.data.redis.cluster.nodes=127.0.0.1:7000").run(context -> {
            ClientOptions options = context.getBean(LettuceConnectionFactory.class)
                    .getClientConfiguration().getClientOptions().orElseThrow();
            assertThat(options).isInstanceOf(ClusterClientOptions.class);
            assertThat(options.getDisconnectedBehavior())
                    .isEqualTo(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
        });
    }

    @Test
    void cacheReadFallsBackToSourceAtOnceWhileDisconnected(CapturedOutput output) {
        runner().run(context -> {
            disconnect(context.getBean(LettuceConnectionFactory.class));

            long start = System.nanoTime();
            Item item = context.getBean(ItemService.class).getItemById("1");
            long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();

            assertThat(item).isNotNull();
            assertThat(item.getName()).isEqualTo("Enterprise SSD");
            assertThat(elapsedMs).isLessThan(3000);
            assertThat(output).contains("Currently not connected. Commands are rejected.");
        });
    }

    @Test
    void apiHealthReturns503AtOnceWhileDisconnected() {
        runner().run(context -> {
            disconnect(context.getBean(LettuceConnectionFactory.class));

            long start = System.nanoTime();
            ResponseEntity<Map<String, Object>> response =
                    context.getBean(RedisDemoController.class).checkHealth();
            long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();

            assertThat(response.getStatusCode().value()).isEqualTo(503);
            assertThat(elapsedMs).isLessThan(2000);
        });
    }
}
