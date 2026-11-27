package com.quasys.redis;

import com.jayway.jsonpath.JsonPath;
import com.quasys.redis.support.FakeRedisServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AC1, AC2, Behavior 3: probes stay UP while Redis is unreachable, the full health shows Redis
 * DOWN, actuator lives only on the management port and exposes only health and metrics.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "management.server.port=0",
        "spring.data.redis.host=127.0.0.1",
        "spring.data.redis.ssl.enabled=false"})
class ActuatorProbesTest {

    @DynamicPropertySource
    static void redisPort(DynamicPropertyRegistry registry) {
        int port = FakeRedisServer.unusedPort(); // nothing listens there, so Redis is unreachable
        registry.add("spring.data.redis.port", () -> port);
    }

    @LocalServerPort
    private int serverPort;

    @LocalManagementPort
    private int managementPort;

    @Autowired
    private TestRestTemplate rest;

    private ResponseEntity<String> get(int port, String path) {
        return rest.getForEntity("http://localhost:" + port + path, String.class);
    }

    @Test
    void livenessAndReadinessStayUpWhileRedisIsDown() {
        for (String path : new String[] {"/actuator/health/liveness", "/actuator/health/readiness"}) {
            ResponseEntity<String> response = get(managementPort, path);
            assertThat(response.getStatusCode().value()).as(path).isEqualTo(200);
            assertThat(JsonPath.<String>read(response.getBody(), "$.status")).as(path).isEqualTo("UP");
        }
    }

    @Test
    void fullHealthShowsRedisDown() {
        ResponseEntity<String> response = get(managementPort, "/actuator/health");
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(JsonPath.<String>read(response.getBody(), "$.components.redis.status")).isEqualTo("DOWN");
    }

    @Test
    void applicationPortHasNoActuator() {
        assertThat(get(serverPort, "/actuator/health").getStatusCode().value()).isEqualTo(404);
        assertThat(get(serverPort, "/actuator/metrics").getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void managementPortExposesOnlyHealthAndMetrics() {
        for (String path : new String[] {"/actuator/env", "/actuator/beans", "/actuator"}) {
            assertThat(get(managementPort, path).getStatusCode().value()).as(path).isEqualTo(404);
        }
        assertThat(get(managementPort, "/actuator/metrics").getStatusCode().value()).isEqualTo(200);
    }
}
