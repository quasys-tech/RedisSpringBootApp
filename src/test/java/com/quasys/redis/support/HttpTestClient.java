package com.quasys.redis.support;

import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

/**
 * Plain HTTP GET for tests that start the app on a random port. 4xx and 5xx responses come back
 * as a {@link ResponseEntity} instead of an exception, so tests can assert on status codes.
 */
public final class HttpTestClient {

    private static final RestClient CLIENT = RestClient.builder()
            .defaultStatusHandler(status -> true, (request, response) -> { })
            .build();

    private HttpTestClient() {
    }

    public static ResponseEntity<String> get(String url) {
        return CLIENT.get().uri(url).retrieve().toEntity(String.class);
    }
}
