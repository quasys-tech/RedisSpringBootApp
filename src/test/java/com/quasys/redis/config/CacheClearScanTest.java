package com.quasys.redis.config;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisKeyCommands;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AC6: clearing a cache deletes its keys in SCAN batches of 1000 and never sends KEYS.
 * Uses Mockito only, so no Redis server is needed.
 */
class CacheClearScanTest {

    @Test
    @SuppressWarnings("unchecked")
    void clearDeletesAllKeysInScanBatchesWithoutKeys() {
        List<byte[]> keys = new ArrayList<>();
        for (int i = 0; i < 2500; i++) {
            keys.add(("items:" + i).getBytes(StandardCharsets.UTF_8));
        }
        Iterator<byte[]> iterator = keys.iterator();
        Cursor<byte[]> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenAnswer(invocation -> iterator.hasNext());
        when(cursor.next()).thenAnswer(invocation -> iterator.next());

        RedisKeyCommands keyCommands = mock(RedisKeyCommands.class);
        when(keyCommands.scan(any(ScanOptions.class))).thenReturn(cursor);
        RedisConnection connection = mock(RedisConnection.class);
        when(connection.keyCommands()).thenReturn(keyCommands);
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        when(factory.getConnection()).thenReturn(connection);

        RedisConfigurationProperties properties = new RedisConfigurationProperties();
        properties.setKeyPrefix("");
        properties.setCacheTtls(Map.of("items", 300L));

        new CacheConfiguration(properties).cacheManager(factory).getCache("items").clear();

        ArgumentCaptor<ScanOptions> scanOptions = ArgumentCaptor.forClass(ScanOptions.class);
        verify(keyCommands, times(1)).scan(scanOptions.capture());
        assertThat(scanOptions.getValue().getCount()).isEqualTo(1000L);
        assertThat(scanOptions.getValue().getPattern()).isEqualTo("items:*");

        // Mockito 5 captures a varargs call as a whole when the captor has the array type
        ArgumentCaptor<byte[][]> deleted = ArgumentCaptor.forClass(byte[][].class);
        verify(keyCommands, times(3)).del(deleted.capture());
        assertThat(deleted.getAllValues()).extracting(batch -> batch.length).containsExactly(1000, 1000, 500);
        List<String> deletedKeys = deleted.getAllValues().stream()
                .flatMap(Arrays::stream)
                .map(key -> new String(key, StandardCharsets.UTF_8))
                .collect(Collectors.toList());
        assertThat(deletedKeys).hasSize(2500).doesNotHaveDuplicates();

        verify(keyCommands, never()).keys(any(byte[].class));
    }
}
