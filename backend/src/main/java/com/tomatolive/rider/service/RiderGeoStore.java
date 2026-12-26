package com.tomatolive.rider.service;

import com.tomatolive.dispatch.config.DispatchProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Atomic Redis GEO + metadata hash store for live rider locations.
 *
 * Keys:
 *   geo:riders:online     - Sorted set (GEO) storing member=<riderId>
 *   rider:loc:<riderId>   - Hash storing ts (epoch millis), lat, lng with remaining freshness TTL
 */
@Component
public class RiderGeoStore {

    private static final Logger log = LoggerFactory.getLogger(RiderGeoStore.class);

    public static final String GEO_KEY = "geo:riders:online";
    public static final String LOC_KEY_PREFIX = "rider:loc:";
    private static final byte[] TS_FIELD_BYTES = "ts".getBytes(StandardCharsets.UTF_8);

    /**
     * Atomically enforces monotonic timestamps in Redis and sets remaining freshness TTL.
     *
     * Return codes:
     *   1  = updated GEO + metadata hash (newer or equal timestamp repair)
     *   0  = skipped (strictly older timestamp than existing Redis entry)
     *  -1  = removed from GEO + metadata hash (remaining TTL <= 0)
     */
    private static final DefaultRedisScript<Long> UPDATE_RIDER_LOCATION_SCRIPT = new DefaultRedisScript<>("""
            local existingTs = redis.call('HGET', KEYS[2], 'ts')
            if existingTs and tonumber(existingTs) > tonumber(ARGV[4]) then
              return 0
            end
            local ttl = tonumber(ARGV[5])
            if ttl <= 0 then
              redis.call('ZREM', KEYS[1], ARGV[1])
              redis.call('DEL', KEYS[2])
              return -1
            end
            redis.call('GEOADD', KEYS[1], ARGV[2], ARGV[3], ARGV[1])
            redis.call('HSET', KEYS[2], 'ts', ARGV[4], 'lat', ARGV[3], 'lng', ARGV[2])
            redis.call('PEXPIRE', KEYS[2], ttl)
            return 1
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final DispatchProperties dispatchProperties;

    public RiderGeoStore(StringRedisTemplate redisTemplate, DispatchProperties dispatchProperties) {
        this.redisTemplate = redisTemplate;
        this.dispatchProperties = dispatchProperties;
    }

    public static String locKey(UUID riderId) {
        return LOC_KEY_PREFIX + riderId;
    }

    /**
     * Atomically updates or repairs the rider's Redis GEO entry.
     * Equal timestamps are accepted so retries after a PG-commit/Redis-failure can repair Redis
     * using authoritative PostgreSQL coordinates.
     */
    public long upsertLocationAtomic(
            UUID riderId,
            BigDecimal latitude,
            BigDecimal longitude,
            long timestampMillis,
            long remainingTtlMillis
    ) {
        Long result = redisTemplate.execute(
                UPDATE_RIDER_LOCATION_SCRIPT,
                List.of(GEO_KEY, locKey(riderId)),
                riderId.toString(),
                longitude.toPlainString(),
                latitude.toPlainString(),
                String.valueOf(timestampMillis),
                String.valueOf(remainingTtlMillis)
        );
        return result == null ? 0L : result;
    }

    public void removeRider(UUID riderId) {
        removeRiderId(riderId.toString());
    }

    public void removeRiderId(String riderIdStr) {
        redisTemplate.opsForZSet().remove(GEO_KEY, riderIdStr);
        redisTemplate.delete(LOC_KEY_PREFIX + riderIdStr);
    }

    /**
     * Queries nearby riders from Redis GEO and validates freshness using a single pipelined batch
     * of HGET commands (1 Redis round trip instead of N sequential HGETs).
     * Opportunistically removes malformed or stale/ghost entries from GEO + metadata hashes.
     */
    public List<NearbyRiderCandidate> findNearbyFreshCandidates(
            double latitude,
            double longitude,
            double radiusKm,
            int limit,
            long nowMillis
    ) {
        long offlineMillis = dispatchProperties.resolvedRiderOfflineMillis();
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redisTemplate.opsForGeo().search(
                GEO_KEY,
                GeoReference.fromCoordinate(longitude, latitude),
                new Distance(radiusKm, Metrics.KILOMETERS),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs()
                        .includeDistance()
                        .sortAscending()
                        .limit(limit)
        );

        if (results == null || results.getContent().isEmpty()) {
            return List.of();
        }

        List<ParsedGeoMember> parsed = new ArrayList<>(results.getContent().size());
        List<String> staleMembers = new ArrayList<>();
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> geoResult : results) {
            RedisGeoCommands.GeoLocation<String> loc = geoResult.getContent();
            String member = loc.getName();
            UUID riderId;
            try {
                riderId = UUID.fromString(member);
            } catch (IllegalArgumentException ex) {
                log.warn("Removing malformed rider member from {}: {}", GEO_KEY, member);
                staleMembers.add(member);
                continue;
            }
            int distanceMeters = geoResult.getDistance() == null
                    ? 0
                    : (int) Math.round(geoResult.getDistance().in(Metrics.KILOMETERS).getValue() * 1000.0);
            parsed.add(new ParsedGeoMember(member, riderId, Math.max(0, distanceMeters)));
        }

        if (!parsed.isEmpty()) {
            List<Object> tsResults = redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
                for (ParsedGeoMember item : parsed) {
                    byte[] keyBytes = (LOC_KEY_PREFIX + item.member()).getBytes(StandardCharsets.UTF_8);
                    connection.hashCommands().hGet(keyBytes, TS_FIELD_BYTES);
                }
                return null;
            });

            List<NearbyRiderCandidate> candidates = new ArrayList<>(parsed.size());
            for (int i = 0; i < parsed.size(); i++) {
                ParsedGeoMember item = parsed.get(i);
                Object tsRaw = (tsResults != null && i < tsResults.size()) ? tsResults.get(i) : null;
                if (tsRaw == null) {
                    staleMembers.add(item.member());
                    continue;
                }

                long tsMillis;
                try {
                    String tsStr = (tsRaw instanceof byte[] bytes)
                            ? new String(bytes, StandardCharsets.UTF_8)
                            : tsRaw.toString();
                    tsMillis = Long.parseLong(tsStr);
                } catch (NumberFormatException ex) {
                    staleMembers.add(item.member());
                    continue;
                }

                if (nowMillis - tsMillis > offlineMillis) {
                    staleMembers.add(item.member());
                    continue;
                }

                candidates.add(new NearbyRiderCandidate(item.riderId(), item.distanceMeters()));
            }

            if (!staleMembers.isEmpty()) {
                removeRiderIdsBatched(staleMembers);
            }
            return candidates;
        }

        if (!staleMembers.isEmpty()) {
            removeRiderIdsBatched(staleMembers);
        }
        return List.of();
    }

    private void removeRiderIdsBatched(List<String> riderIds) {
        redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            byte[] geoKeyBytes = GEO_KEY.getBytes(StandardCharsets.UTF_8);
            for (String riderIdStr : riderIds) {
                connection.zSetCommands().zRem(geoKeyBytes, riderIdStr.getBytes(StandardCharsets.UTF_8));
                connection.keyCommands().del((LOC_KEY_PREFIX + riderIdStr).getBytes(StandardCharsets.UTF_8));
            }
            return null;
        });
    }

    private record ParsedGeoMember(String member, UUID riderId, int distanceMeters) {
    }

    /**
     * Removes any GEO member that is absent from the authoritative fresh rider set
     * and whose metadata hash is expired or missing.
     */
    public int pruneStaleGeoMembers(Set<String> validFreshRiderIds, long nowMillis) {
        Set<String> members = redisTemplate.opsForZSet().range(GEO_KEY, 0, -1);
        if (members == null || members.isEmpty()) {
            return 0;
        }
        long offlineMillis = dispatchProperties.resolvedRiderOfflineMillis();
        int removed = 0;
        for (String member : members) {
            if (validFreshRiderIds.contains(member)) {
                continue;
            }
            Object tsRaw = redisTemplate.opsForHash().get(LOC_KEY_PREFIX + member, "ts");
            boolean stale = true;
            if (tsRaw != null) {
                try {
                    long tsMillis = Long.parseLong(tsRaw.toString());
                    stale = (nowMillis - tsMillis > offlineMillis);
                } catch (NumberFormatException ignored) {
                    stale = true;
                }
            }
            if (stale) {
                removeRiderId(member);
                removed += 1;
            }
        }
        return removed;
    }

    public record NearbyRiderCandidate(UUID riderId, int distanceMeters) {
    }

    /**
     * Read-only lookup of a rider's current Redis location metadata hash (separate from PostgreSQL).
     */
    public java.util.Optional<RedisLocationSnapshot> getLocationMetadata(UUID riderId) {
        List<Object> values = redisTemplate.opsForHash().multiGet(locKey(riderId), List.of("ts", "lat", "lng"));
        if (values == null || values.size() < 3 || values.get(0) == null || values.get(1) == null || values.get(2) == null) {
            return java.util.Optional.empty();
        }
        try {
            long tsMillis = Long.parseLong(values.get(0).toString());
            BigDecimal lat = new BigDecimal(values.get(1).toString());
            BigDecimal lng = new BigDecimal(values.get(2).toString());
            return java.util.Optional.of(new RedisLocationSnapshot(tsMillis, lat, lng));
        } catch (NumberFormatException ex) {
            log.warn("Ignoring malformed Redis location metadata for riderId={}", riderId);
            return java.util.Optional.empty();
        }
    }

    public record RedisLocationSnapshot(long timestampMillis, BigDecimal latitude, BigDecimal longitude) {
    }
}
