package com.tomatolive.tracking.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.order.domain.OrderStatus;
import com.tomatolive.tracking.api.dto.TrackingEvent;
import com.tomatolive.tracking.api.dto.TrackingLocationPayload;
import com.tomatolive.tracking.api.dto.TrackingRiderAssignedPayload;
import com.tomatolive.tracking.api.dto.TrackingRiderOfflinePayload;
import com.tomatolive.tracking.api.dto.TrackingStatusPayload;
import com.tomatolive.tracking.config.TrackingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Publishes live tracking events atomically to Redis using separate retention keys:
 *   - tracking:milestones:<orderId>  (Redis Stream: status, rider_assigned, rider_offline)
 *   - tracking:location:<orderId>    (Hash: latest-only GPS update, omitted from milestone stream)
 *   - tracking:order:meta:<orderId>  (Hash: monotonic Lua publish guards)
 *   - tracking:order:<orderId>       (Pub/Sub channel for live fan-out across backend instances)
 *
 * All publish failures are logged and mark TrackingHealthMonitor degraded without throwing,
 * so committed PostgreSQL transactions and rider API responses are never rolled back.
 */
@Component
public class TrackingEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(TrackingEventPublisher.class);

    public static final String CHANNEL_PREFIX = "tracking:order:";
    public static final String MILESTONES_PREFIX = "tracking:milestones:";
    public static final String LOCATION_PREFIX = "tracking:location:";
    public static final String META_PREFIX = "tracking:order:meta:";

    private static final DefaultRedisScript<String> PUBLISH_STATUS_LUA = new DefaultRedisScript<>("""
            local maxRank = tonumber(redis.call('HGET', KEYS[1], 'maxStatusRank') or '0')
            local maxAt = tonumber(redis.call('HGET', KEYS[1], 'maxStatusAt') or '0')
            local incRank = tonumber(ARGV[1])
            local incAt = tonumber(ARGV[2])
            if incRank < maxRank then
              return nil
            end
            if incRank == maxRank and incAt <= maxAt then
              return nil
            end
            redis.call('HSET', KEYS[1], 'maxStatusRank', ARGV[1], 'maxStatusAt', ARGV[2])
            redis.call('EXPIRE', KEYS[1], ARGV[4])
            local id = redis.call('XADD', KEYS[2], 'MAXLEN', '~', ARGV[3], '*', 'type', 'status', 'payload', ARGV[5])
            redis.call('EXPIRE', KEYS[2], ARGV[4])
            redis.call('PUBLISH', KEYS[3], id .. '|status|' .. ARGV[5])
            return id
            """, String.class);

    /**
     * Decoupled from status ordering: never checks or modifies maxStatusRank for status,
     * only suppresses after DELIVERED (5) or on duplicate/older assignment timestamp.
     */
    private static final DefaultRedisScript<String> PUBLISH_RIDER_ASSIGNED_LUA = new DefaultRedisScript<>("""
            local maxRank = tonumber(redis.call('HGET', KEYS[1], 'maxStatusRank') or '0')
            if maxRank >= 5 then
              return nil
            end
            local lastRider = redis.call('HGET', KEYS[1], 'lastAssignedRiderId') or ''
            local lastAt = tonumber(redis.call('HGET', KEYS[1], 'lastAssignedAt') or '0')
            local incAt = tonumber(ARGV[2])
            if lastRider == ARGV[1] and incAt <= lastAt then
              return nil
            end
            if incAt < lastAt then
              return nil
            end
            redis.call('HSET', KEYS[1], 'lastAssignedRiderId', ARGV[1], 'lastAssignedAt', ARGV[2])
            redis.call('EXPIRE', KEYS[1], ARGV[4])
            local id = redis.call('XADD', KEYS[2], 'MAXLEN', '~', ARGV[3], '*', 'type', 'rider_assigned', 'payload', ARGV[5])
            redis.call('EXPIRE', KEYS[2], ARGV[4])
            redis.call('PUBLISH', KEYS[3], id .. '|rider_assigned|' .. ARGV[5])
            return id
            """, String.class);

    private static final DefaultRedisScript<String> PUBLISH_RIDER_OFFLINE_LUA = new DefaultRedisScript<>("""
            local maxRank = tonumber(redis.call('HGET', KEYS[1], 'maxStatusRank') or '0')
            if maxRank >= 5 then
              return nil
            end
            local maxLocTs = tonumber(redis.call('HGET', KEYS[1], 'maxLocationTs') or '0')
            local lastOffAt = tonumber(redis.call('HGET', KEYS[1], 'maxRiderOfflineAt') or '0')
            local incLastLocAt = tonumber(ARGV[1])
            if maxLocTs > incLastLocAt then
              return nil
            end
            if incLastLocAt > 0 and incLastLocAt <= lastOffAt then
              return nil
            end
            redis.call('HSET', KEYS[1], 'maxRiderOfflineAt', ARGV[1])
            redis.call('EXPIRE', KEYS[1], ARGV[4])
            local id = redis.call('XADD', KEYS[2], 'MAXLEN', '~', ARGV[3], '*', 'type', 'rider_offline', 'payload', ARGV[5])
            redis.call('EXPIRE', KEYS[2], ARGV[4])
            redis.call('PUBLISH', KEYS[3], id .. '|rider_offline|' .. ARGV[5])
            return id
            """, String.class);

    /**
     * Stores ONLY latest location in tracking:location:<orderId> and publishes with an empty
     * ID segment so high-frequency GPS packets never evict milestones or overwrite Last-Event-ID.
     */
    private static final DefaultRedisScript<String> PUBLISH_LOCATION_LUA = new DefaultRedisScript<>("""
            local maxRank = tonumber(redis.call('HGET', KEYS[1], 'maxStatusRank') or '0')
            if maxRank >= 5 then
              return nil
            end
            local maxLocTs = tonumber(redis.call('HGET', KEYS[1], 'maxLocationTs') or '0')
            local incTs = tonumber(ARGV[1])
            if incTs <= maxLocTs then
              return nil
            end
            redis.call('HSET', KEYS[1], 'maxLocationTs', ARGV[1])
            redis.call('EXPIRE', KEYS[1], ARGV[2])
            redis.call('HSET', KEYS[2], 'ts', ARGV[1], 'payload', ARGV[3])
            redis.call('EXPIRE', KEYS[2], ARGV[2])
            redis.call('PUBLISH', KEYS[3], '|location|' .. ARGV[3])
            return 'OK'
            """, String.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final TrackingProperties properties;
    private final TrackingHealthMonitor healthMonitor;

    public TrackingEventPublisher(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            TrackingProperties properties,
            TrackingHealthMonitor healthMonitor
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.healthMonitor = healthMonitor;
    }

    public static String channelKey(UUID orderId) {
        return CHANNEL_PREFIX + orderId;
    }

    public static String milestonesKey(UUID orderId) {
        return MILESTONES_PREFIX + orderId;
    }

    public static String locationKey(UUID orderId) {
        return LOCATION_PREFIX + orderId;
    }

    public static String metaKey(UUID orderId) {
        return META_PREFIX + orderId;
    }

    public String publishStatus(TrackingStatusPayload payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            int rank = TrackingEvent.statusRank(payload.status());
            long atMs = payload.timestamp() == null ? System.currentTimeMillis() : payload.timestamp().toEpochMilli();
            String id = redisTemplate.execute(
                    PUBLISH_STATUS_LUA,
                    List.of(metaKey(payload.orderId()), milestonesKey(payload.orderId()), channelKey(payload.orderId())),
                    String.valueOf(rank),
                    String.valueOf(atMs),
                    String.valueOf(properties.resolvedMilestoneMaxLen()),
                    String.valueOf(properties.resolvedMilestoneTtlSeconds()),
                    json
            );
            healthMonitor.markAvailable();
            return id;
        } catch (JsonProcessingException ex) {
            log.error("Failed to serialize status tracking payload for order {}", payload.orderId(), ex);
            return null;
        } catch (Exception ex) {
            healthMonitor.markUnavailable(ex.getMessage());
            log.warn("Failed to publish status tracking event for order {}: {}", payload.orderId(), ex.getMessage());
            return null;
        }
    }

    public String publishRiderAssigned(TrackingRiderAssignedPayload payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            String riderIdStr = payload.rider() == null || payload.rider().id() == null ? "" : payload.rider().id().toString();
            long assignedAtMs = payload.assignedAt() == null ? System.currentTimeMillis() : payload.assignedAt().toEpochMilli();
            String id = redisTemplate.execute(
                    PUBLISH_RIDER_ASSIGNED_LUA,
                    List.of(metaKey(payload.orderId()), milestonesKey(payload.orderId()), channelKey(payload.orderId())),
                    riderIdStr,
                    String.valueOf(assignedAtMs),
                    String.valueOf(properties.resolvedMilestoneMaxLen()),
                    String.valueOf(properties.resolvedMilestoneTtlSeconds()),
                    json
            );
            healthMonitor.markAvailable();
            return id;
        } catch (JsonProcessingException ex) {
            log.error("Failed to serialize rider_assigned payload for order {}", payload.orderId(), ex);
            return null;
        } catch (Exception ex) {
            healthMonitor.markUnavailable(ex.getMessage());
            log.warn("Failed to publish rider_assigned event for order {}: {}", payload.orderId(), ex.getMessage());
            return null;
        }
    }

    public String publishRiderOffline(TrackingRiderOfflinePayload payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            long lastLocAtMs = payload.lastLocationAt() == null ? 0L : payload.lastLocationAt().toEpochMilli();
            String id = redisTemplate.execute(
                    PUBLISH_RIDER_OFFLINE_LUA,
                    List.of(metaKey(payload.orderId()), milestonesKey(payload.orderId()), channelKey(payload.orderId())),
                    String.valueOf(lastLocAtMs),
                    String.valueOf(lastLocAtMs),
                    String.valueOf(properties.resolvedMilestoneMaxLen()),
                    String.valueOf(properties.resolvedMilestoneTtlSeconds()),
                    json
            );
            healthMonitor.markAvailable();
            return id;
        } catch (JsonProcessingException ex) {
            log.error("Failed to serialize rider_offline payload for order {}", payload.orderId(), ex);
            return null;
        } catch (Exception ex) {
            healthMonitor.markUnavailable(ex.getMessage());
            log.warn("Failed to publish rider_offline event for order {}: {}", payload.orderId(), ex.getMessage());
            return null;
        }
    }

    public boolean publishLocation(TrackingLocationPayload payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            long locTsMs = payload.locationTimestamp() == null ? System.currentTimeMillis() : payload.locationTimestamp().toEpochMilli();
            String result = redisTemplate.execute(
                    PUBLISH_LOCATION_LUA,
                    List.of(metaKey(payload.orderId()), locationKey(payload.orderId()), channelKey(payload.orderId())),
                    String.valueOf(locTsMs),
                    String.valueOf(properties.resolvedLocationTtlSeconds()),
                    json
            );
            healthMonitor.markAvailable();
            return "OK".equals(result);
        } catch (JsonProcessingException ex) {
            log.error("Failed to serialize location tracking payload for order {}", payload.orderId(), ex);
            return false;
        } catch (Exception ex) {
            healthMonitor.markUnavailable(ex.getMessage());
            log.warn("Failed to publish location tracking event for order {}: {}", payload.orderId(), ex.getMessage());
            return false;
        }
    }

    public static int rankOf(OrderStatus status) {
        return TrackingEvent.statusRank(status);
    }
}
