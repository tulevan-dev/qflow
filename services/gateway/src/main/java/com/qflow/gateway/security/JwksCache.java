package com.qflow.gateway.security;

import com.nimbusds.jose.jwk.RSAKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import reactor.core.publisher.Mono;

public final class JwksCache {

    private final JwksSource source;
    private final Clock clock;
    private final Duration ttl;
    private final Duration refetchInterval;
    private final Object lock = new Object();

    private Map<String, RSAKey> keys = Map.of();
    private Instant fetchedAt;
    private Instant lastFetchAt;
    private Mono<Map<String, RSAKey>> inFlight;

    public JwksCache(JwksSource source, Clock clock, Duration ttl, Duration refetchInterval) {
        this.source = Objects.requireNonNull(source, "source must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.ttl = requirePositive(ttl, "ttl");
        this.refetchInterval = requirePositive(refetchInterval, "refetchInterval");
    }

    /** Empty when the kid is unknown. Fails when no unexpired key set can be obtained. */
    public Mono<RSAKey> find(String kid) {
        if (kid == null || kid.isBlank()) {
            return Mono.empty();
        }
        return Mono.defer(() -> lookup(kid));
    }

    private Mono<RSAKey> lookup(String kid) {
        Instant now = clock.instant();
        Mono<Map<String, RSAKey>> fetch;
        boolean fresh;
        synchronized (lock) {
            fresh = isFresh(now);
            if (fresh) {
                RSAKey cached = keys.get(kid);
                if (cached != null) {
                    return Mono.just(cached);
                }
                if (inFlight == null && isWithinRefetchInterval(now)) {
                    return Mono.empty();
                }
            }
            if (inFlight == null) {
                inFlight = startFetch(now);
                lastFetchAt = now;
            }
            fetch = inFlight;
        }
        Mono<Map<String, RSAKey>> effective =
                fresh ? fetch.onErrorResume(ex -> Mono.empty()) : fetch;
        return effective.mapNotNull(map -> map.get(kid));
    }

    private Mono<Map<String, RSAKey>> startFetch(Instant startedAt) {
        AtomicReference<Mono<Map<String, RSAKey>>> holder = new AtomicReference<>();
        Mono<Map<String, RSAKey>> fetch =
                Mono.defer(source::fetch)
                        .doOnNext(fetched -> recordSuccess(fetched, startedAt))
                        .doFinally(signal -> clearInFlight(holder.get()))
                        .cache();
        holder.set(fetch);
        return fetch;
    }

    private void recordSuccess(Map<String, RSAKey> fetched, Instant startedAt) {
        Map<String, RSAKey> snapshot = Map.copyOf(fetched);
        synchronized (lock) {
            keys = snapshot;
            fetchedAt = startedAt;
        }
    }

    private void clearInFlight(Mono<Map<String, RSAKey>> finished) {
        synchronized (lock) {
            if (inFlight == finished) {
                inFlight = null;
            }
        }
    }

    private boolean isFresh(Instant now) {
        return fetchedAt != null && now.isBefore(fetchedAt.plus(ttl));
    }

    private boolean isWithinRefetchInterval(Instant now) {
        return lastFetchAt != null && now.isBefore(lastFetchAt.plus(refetchInterval));
    }

    private static Duration requirePositive(Duration value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (!value.isPositive()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
