package com.tomatolive.tracking.config;

import com.tomatolive.tracking.service.TrackingHealthMonitor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Configuration
@EnableConfigurationProperties(TrackingProperties.class)
public class TrackingConfig {

    private static final Logger log = LoggerFactory.getLogger(TrackingConfig.class);

    @Bean
    public RedisMessageListenerContainer trackingRedisMessageListenerContainer(
            RedisConnectionFactory connectionFactory,
            TrackingHealthMonitor healthMonitor
    ) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.setErrorHandler(ex -> {
            healthMonitor.markUnavailable("Pub/Sub listener error: " + ex.getMessage());
            log.warn("RedisMessageListenerContainer error: {}", ex.getMessage());
        });
        return container;
    }

    /**
     * Dedicated bounded writer pool for blocking Tomcat SseEmitter writes.
     * Isolated from Tomcat HTTP threads, Redis listener thread, and dispatch schedulers/workers.
     */
    @Bean(name = "sseWriterExecutor", destroyMethod = "shutdownNow")
    public ExecutorService sseWriterExecutor(TrackingProperties properties) {
        AtomicInteger idx = new AtomicInteger(1);
        return new ThreadPoolExecutor(
                properties.resolvedWriterCoreThreads(),
                properties.resolvedWriterMaxThreads(),
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(properties.resolvedWriterQueueCapacity()),
                runnable -> {
                    Thread t = new Thread(runnable, "sse-writer-" + idx.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy()
        );
    }
}
