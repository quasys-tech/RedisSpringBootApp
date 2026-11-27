package com.quasys.redis;

import com.jayway.jsonpath.JsonPath;
import com.quasys.redis.support.FakeRedisServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * AC9: after one cached request, {@code /actuator/metrics} lists Lettuce, JVM and HTTP metrics.
 * Redis is the offline {@link FakeRedisServer}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.ssl.enabled=false",
        "spring.data.redis.protocol=RESP2"})
class ActuatorMetricsTest {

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

    @LocalManagementPort
    private int managementPort;

    @Autowired
    private TestRestTemplate rest;

    @Test
    void metricsListLettuceJvmAndHttp() {
        ResponseEntity<String> item = rest.getForEntity("http://localhost:" + serverPort + "/api/items/1", String.class);
        assertThat(item.getStatusCode().value()).isEqualTo(200);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            String body = rest.getForObject("http://localhost:" + managementPort + "/actuator/metrics", String.class);
            List<String> names = JsonPath.read(body, "$.names");
            assertThat(names).contains("lettuce.command.completion", "jvm.memory.used", "http.server.requests");
        });
    }
}
