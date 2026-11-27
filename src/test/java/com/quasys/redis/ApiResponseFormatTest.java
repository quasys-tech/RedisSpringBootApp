package com.quasys.redis;

import com.jayway.jsonpath.JsonPath;
import com.quasys.redis.support.FakeRedisServer;
import com.quasys.redis.support.HttpTestClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec C Behavior 4: REST response fields, their order and the date and duration formats are
 * recorded on Boot 3.3.4 and must stay the same after the upgrade.
 * Redis is the offline {@link FakeRedisServer}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.ssl.enabled=false",
        "spring.data.redis.protocol=RESP2"})
class ApiResponseFormatTest {

    static final FakeRedisServer REDIS = FakeRedisServer.start();

    @DynamicPropertySource
    static void redisPort(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.port", REDIS::port);
    }

    @AfterAll
    static void stopRedis() {
        REDIS.close();
    }

    @LocalServerPort
    private int serverPort;

    private ResponseEntity<String> get(String path) {
        return HttpTestClient.get("http://localhost:" + serverPort + path);
    }

    @Test
    void infoKeepsResponseFields() {
        ResponseEntity<String> response = get("/api/info");
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        String body = response.getBody();

        assertThat(JsonPath.<Map<String, Object>>read(body, "$").keySet())
                .containsExactly("connection", "client", "socketTuning", "sslTls", "cacheTtlsSeconds");
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.connection").keySet())
                .containsExactly("host", "port", "username", "databaseIndex", "keyPrefix", "timeout");
        assertThat(JsonPath.<String>read(body, "$.connection.timeout")).isEqualTo("PT5S");
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.client").keySet())
                .contains("driver", "poolingEnabled", "shareNativeConnection", "clusterMode", "protocol",
                        "autoReconnect", "pingBeforeActivate", "reconnectDelayMax");
        assertThat(JsonPath.<String>read(body, "$.socketTuning.connectTimeout")).isEqualTo("PT5S");
        assertThat(JsonPath.<Integer>read(body, "$.cacheTtlsSeconds.items")).isEqualTo(300);
    }

    @Test
    void itemKeepsResponseFields() {
        ResponseEntity<String> response = get("/api/items/1");
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        String body = response.getBody();

        assertThat(JsonPath.<Map<String, Object>>read(body, "$").keySet())
                .containsExactly("id", "name", "category", "price", "createdAt");
        assertThat(JsonPath.<Double>read(body, "$.price")).isEqualTo(299.99);
        assertThat(JsonPath.<String>read(body, "$.createdAt"))
                .matches("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?$");
    }
}
