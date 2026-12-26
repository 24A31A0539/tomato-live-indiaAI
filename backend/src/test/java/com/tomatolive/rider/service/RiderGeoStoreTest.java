package com.tomatolive.rider.service;

import com.tomatolive.dispatch.config.DispatchProperties;
import com.tomatolive.rider.service.RiderGeoStore.NearbyRiderCandidate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.connection.RedisHashCommands;
import org.springframework.data.redis.connection.RedisKeyCommands;
import org.springframework.data.redis.connection.RedisZSetCommands;
import org.springframework.data.redis.core.GeoOperations;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RiderGeoStoreTest {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private GeoOperations<String, String> geoOps;

    private RiderGeoStore geoStore;

    @BeforeEach
    void setUp() {
        DispatchProperties props = new DispatchProperties(
                true, true, true, 3, 5.0, 100, 30L, 60L, 5L, 10,
                "stream:dispatch:orders", "dispatch-workers", 4, 1000L
        );
        geoStore = new RiderGeoStore(redisTemplate, props);
        when(redisTemplate.opsForGeo()).thenReturn(geoOps);
    }

    @Test
    @SuppressWarnings("unchecked")
    void batchesFreshnessLookupWithSinglePipelinedHgetAndRemovesStaleGhosts() {
        UUID freshId = UUID.randomUUID();
        UUID staleId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        long now = System.currentTimeMillis();

        GeoResults<RedisGeoCommands.GeoLocation<String>> geoResults = new GeoResults<>(List.of(
                new GeoResult<>(new RedisGeoCommands.GeoLocation<>(freshId.toString(), null), new Distance(0.35, Metrics.KILOMETERS)),
                new GeoResult<>(new RedisGeoCommands.GeoLocation<>(staleId.toString(), null), new Distance(0.50, Metrics.KILOMETERS)),
                new GeoResult<>(new RedisGeoCommands.GeoLocation<>(missingId.toString(), null), new Distance(0.75, Metrics.KILOMETERS)),
                new GeoResult<>(new RedisGeoCommands.GeoLocation<>("not-a-uuid", null), new Distance(0.90, Metrics.KILOMETERS))
        ));
        when(geoOps.search(any(), any(), any(Distance.class), any(RedisGeoCommands.GeoSearchCommandArgs.class)))
                .thenReturn(geoResults);

        RedisConnection conn = mock(RedisConnection.class);
        RedisHashCommands hashCmds = mock(RedisHashCommands.class);
        RedisZSetCommands zSetCmds = mock(RedisZSetCommands.class);
        RedisKeyCommands keyCmds = mock(RedisKeyCommands.class);
        lenient().when(conn.hashCommands()).thenReturn(hashCmds);
        lenient().when(conn.zSetCommands()).thenReturn(zSetCmds);
        lenient().when(conn.keyCommands()).thenReturn(keyCmds);

        when(redisTemplate.executePipelined(any(RedisCallback.class)))
                .thenAnswer(inv -> {
                    RedisCallback<Object> cb = inv.getArgument(0);
                    cb.doInRedis(conn);
                    return Arrays.asList(
                            String.valueOf(now - 5_000L).getBytes(StandardCharsets.UTF_8),
                            String.valueOf(now - 90_000L).getBytes(StandardCharsets.UTF_8),
                            null
                    );
                })
                .thenAnswer(inv -> {
                    RedisCallback<Object> cb = inv.getArgument(0);
                    cb.doInRedis(conn);
                    return List.of();
                });

        List<NearbyRiderCandidate> candidates = geoStore.findNearbyFreshCandidates(17.385, 78.4867, 5.0, 100, now);

        assertThat(candidates).containsExactly(new NearbyRiderCandidate(freshId, 350));
        // 1 pipeline for 3 HGETs + 1 pipeline for ghost cleanup
        verify(hashCmds, times(3)).hGet(any(byte[].class), any(byte[].class));
        verify(zSetCmds, times(3)).zRem(any(byte[].class), any(byte[].class));
        verify(keyCmds, times(3)).del(any(byte[].class));
    }
}
