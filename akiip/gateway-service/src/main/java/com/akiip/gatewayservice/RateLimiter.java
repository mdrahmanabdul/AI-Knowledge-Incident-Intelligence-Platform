package com.akiip.gatewayservice;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Token buckets per user and kind of call (Day 27). A bucket holds {@code perMinute} tokens and refills
 * continuously; each request takes one. Kept in memory: correct for one gateway instance. With several instances
 * the same buckets would move to Redis (the compose stack already runs one), so every instance shares them.
 */
@Component
public class RateLimiter {

    public record Decision(boolean allowed, int limit, int remaining, long retryAfterSeconds) {
    }

    private static final class Bucket {
        double tokens;
        long lastNanos;

        Bucket(double tokens, long now) {
            this.tokens = tokens;
            this.lastNanos = now;
        }
    }

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    public Decision take(String key, int perMinute) {
        long now = System.nanoTime();
        Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket(perMinute, now));
        synchronized (bucket) {
            double refill = (now - bucket.lastNanos) / 60_000_000_000.0 * perMinute;
            bucket.tokens = Math.min(perMinute, bucket.tokens + refill);
            bucket.lastNanos = now;
            if (bucket.tokens >= 1) {
                bucket.tokens -= 1;
                return new Decision(true, perMinute, (int) Math.floor(bucket.tokens), 0);
            }
            long wait = (long) Math.ceil((1 - bucket.tokens) / perMinute * 60);
            return new Decision(false, perMinute, 0, Math.max(1, wait));
        }
    }
}
