package com.quasys.redis.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.protocol.ProtocolVersion;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.Socket;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class FakeRedisServerTest {

    private static RedisClient client(FakeRedisServer server) {
        RedisClient client = RedisClient.create(RedisURI.builder()
                .withHost("127.0.0.1")
                .withPort(server.port())
                .withTimeout(Duration.ofSeconds(2))
                .build());
        client.setOptions(ClientOptions.builder().protocolVersion(ProtocolVersion.RESP2).build());
        return client;
    }

    @Test
    void answersPingGetAndSet() {
        try (FakeRedisServer server = FakeRedisServer.start()) {
            RedisClient client = client(server);
            try (StatefulRedisConnection<String, String> connection = client.connect()) {
                assertThat(connection.sync().ping()).isEqualTo("PONG");
                assertThat(connection.sync().get("k")).isNull();
                assertThat(connection.sync().set("k", "v")).isEqualTo("OK");
                assertThat(server.commands()).contains("PING", "GET", "SET");
            } finally {
                client.shutdown();
            }
        }
    }

    @Test
    void closeDisconnectsClients() {
        FakeRedisServer server = FakeRedisServer.start();
        RedisClient client = client(server);
        try {
            StatefulRedisConnection<String, String> connection = client.connect();
            assertThat(connection.sync().ping()).isEqualTo("PONG");
            server.close();
            await().atMost(Duration.ofSeconds(5)).until(() -> !connection.isOpen());
        } finally {
            server.close();
            client.shutdown();
        }
    }

    @Test
    void unusedPortRefusesConnections() {
        assertThatThrownBy(() -> new Socket(InetAddress.getLoopbackAddress(), FakeRedisServer.unusedPort()).close())
                .isInstanceOf(ConnectException.class);
    }
}
