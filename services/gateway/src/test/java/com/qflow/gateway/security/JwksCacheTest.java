package com.qflow.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.jwk.RSAKey;
import com.qflow.gateway.support.MutableClock;
import com.qflow.gateway.support.TestTokens;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

class JwksCacheTest {

    private static final Instant START = Instant.parse("2026-12-28T12:00:00Z");
    private static final Duration TTL = Duration.ofMinutes(5);
    private static final Duration REFETCH_INTERVAL = Duration.ofSeconds(30);
    private static final RSAKey KEY_1 = TestTokens.KEY.toPublicJWK();
    private static final RSAKey KEY_2 = TestTokens.OTHER_KEY.toPublicJWK();

    @Test
    void firstLookupFetchesThenServesFromCache() {
        var clock = new MutableClock(START);
        var fetches = new AtomicInteger();
        var cache =
                new JwksCache(
                        () -> {
                            fetches.incrementAndGet();
                            return Mono.just(Map.of(KEY_1.getKeyID(), KEY_1));
                        },
                        clock,
                        TTL,
                        REFETCH_INTERVAL);

        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();

        assertThat(fetches.get()).isEqualTo(1);
    }

    @Test
    void refetchesWhenTtlElapses() {
        var clock = new MutableClock(START);
        var fetches = new AtomicInteger();
        var cache =
                new JwksCache(
                        () -> {
                            fetches.incrementAndGet();
                            return Mono.just(Map.of(KEY_1.getKeyID(), KEY_1));
                        },
                        clock,
                        TTL,
                        REFETCH_INTERVAL);

        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        assertThat(fetches.get()).isEqualTo(1);

        clock.advance(Duration.ofMinutes(4).plusSeconds(59));
        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        assertThat(fetches.get()).isEqualTo(1);

        clock.advance(Duration.ofSeconds(1));
        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        assertThat(fetches.get()).isEqualTo(2);
    }

    @Test
    void ttlCountsFromFetchStart() {
        var clock = new MutableClock(START);
        var fetches = new AtomicInteger();
        Sinks.One<Map<String, RSAKey>> sink = Sinks.one();
        var cache =
                new JwksCache(
                        () -> {
                            fetches.incrementAndGet();
                            return sink.asMono();
                        },
                        clock,
                        TTL,
                        REFETCH_INTERVAL);
        Duration fetchDuration = Duration.ofSeconds(10);

        StepVerifier.create(cache.find(KEY_1.getKeyID()))
                .then(() -> {
                    clock.advance(fetchDuration);
                    sink.tryEmitValue(Map.of(KEY_1.getKeyID(), KEY_1)).orThrow();
                })
                .expectNext(KEY_1)
                .verifyComplete();

        clock.advance(TTL.minus(fetchDuration).minusSeconds(1));
        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        assertThat(fetches.get()).isEqualTo(1);

        clock.advance(Duration.ofSeconds(1));
        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        assertThat(fetches.get()).isEqualTo(2);
    }

    @Test
    void unknownKidRefetchesAtMostOncePerInterval() {
        var clock = new MutableClock(START);
        var fetches = new AtomicInteger();
        var cache =
                new JwksCache(
                        () -> {
                            fetches.incrementAndGet();
                            return Mono.just(Map.of(KEY_1.getKeyID(), KEY_1));
                        },
                        clock,
                        TTL,
                        REFETCH_INTERVAL);

        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        StepVerifier.create(cache.find("unknown-0")).verifyComplete();
        assertThat(fetches.get()).isEqualTo(1);

        clock.advance(REFETCH_INTERVAL);
        for (int i = 1; i <= 100; i++) {
            StepVerifier.create(cache.find("unknown-" + i)).verifyComplete();
        }
        assertThat(fetches.get()).isEqualTo(2);
    }

    @Test
    void unknownKidIsFoundAfterRotation() {
        var clock = new MutableClock(START);
        var fetches = new AtomicInteger();
        var keys = new AtomicReference<>(Map.of(KEY_1.getKeyID(), KEY_1));
        var cache =
                new JwksCache(
                        () -> {
                            fetches.incrementAndGet();
                            return Mono.just(keys.get());
                        },
                        clock,
                        TTL,
                        REFETCH_INTERVAL);

        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        assertThat(fetches.get()).isEqualTo(1);

        keys.set(Map.of(KEY_1.getKeyID(), KEY_1, KEY_2.getKeyID(), KEY_2));
        clock.advance(REFETCH_INTERVAL);

        StepVerifier.create(cache.find(KEY_2.getKeyID())).expectNext(KEY_2).verifyComplete();
        assertThat(fetches.get()).isEqualTo(2);
    }

    @Test
    void freshCacheSurvivesSourceFailure() {
        var clock = new MutableClock(START);
        var fetches = new AtomicInteger();
        var failing = new AtomicReference<RuntimeException>();
        var cache =
                new JwksCache(
                        () -> {
                            fetches.incrementAndGet();
                            RuntimeException error = failing.get();
                            if (error != null) {
                                return Mono.error(error);
                            }
                            return Mono.just(Map.of(KEY_1.getKeyID(), KEY_1));
                        },
                        clock,
                        TTL,
                        REFETCH_INTERVAL);

        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        failing.set(new IllegalStateException("identity down"));
        clock.advance(Duration.ofMinutes(1));

        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        assertThat(fetches.get()).isEqualTo(1);
    }

    @Test
    void unknownKidWithFailingSourceIsEmpty() {
        var clock = new MutableClock(START);
        var fetches = new AtomicInteger();
        var failing = new AtomicReference<RuntimeException>();
        var cache =
                new JwksCache(
                        () -> {
                            fetches.incrementAndGet();
                            RuntimeException error = failing.get();
                            if (error != null) {
                                return Mono.error(error);
                            }
                            return Mono.just(Map.of(KEY_1.getKeyID(), KEY_1));
                        },
                        clock,
                        TTL,
                        REFETCH_INTERVAL);

        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        failing.set(new IllegalStateException("identity down"));
        clock.advance(REFETCH_INTERVAL);

        StepVerifier.create(cache.find("unknown-kid")).verifyComplete();
        assertThat(fetches.get()).isEqualTo(2);

        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        assertThat(fetches.get()).isEqualTo(2);
    }

    @Test
    void expiredCacheWithFailingSourceFails() {
        var clock = new MutableClock(START);
        var fetches = new AtomicInteger();
        var failure = new IllegalStateException("identity down");
        var failing = new AtomicReference<RuntimeException>();
        var cache =
                new JwksCache(
                        () -> {
                            fetches.incrementAndGet();
                            RuntimeException error = failing.get();
                            if (error != null) {
                                return Mono.error(error);
                            }
                            return Mono.just(Map.of(KEY_1.getKeyID(), KEY_1));
                        },
                        clock,
                        TTL,
                        REFETCH_INTERVAL);

        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        failing.set(failure);
        clock.advance(TTL);

        StepVerifier.create(cache.find(KEY_1.getKeyID()))
                .expectErrorSatisfies(ex -> assertThat(ex).isSameAs(failure))
                .verify();
        assertThat(fetches.get()).isEqualTo(2);
    }

    @Test
    void recoversOnNextLookupAfterFailure() {
        var clock = new MutableClock(START);
        var fetches = new AtomicInteger();
        var failure = new IllegalStateException("identity starting");
        var failing = new AtomicReference<RuntimeException>(failure);
        var cache =
                new JwksCache(
                        () -> {
                            fetches.incrementAndGet();
                            RuntimeException error = failing.get();
                            if (error != null) {
                                return Mono.error(error);
                            }
                            return Mono.just(Map.of(KEY_1.getKeyID(), KEY_1));
                        },
                        clock,
                        TTL,
                        REFETCH_INTERVAL);

        StepVerifier.create(cache.find(KEY_1.getKeyID()))
                .expectErrorSatisfies(ex -> assertThat(ex).isSameAs(failure))
                .verify();

        failing.set(null);

        StepVerifier.create(cache.find(KEY_1.getKeyID())).expectNext(KEY_1).verifyComplete();
        assertThat(fetches.get()).isEqualTo(2);
    }

    @Test
    void concurrentLookupsShareOneFetch() throws Exception {
        var clock = new MutableClock(START);
        var fetches = new AtomicInteger();
        Sinks.One<Map<String, RSAKey>> sink = Sinks.one();
        var cache =
                new JwksCache(
                        () -> {
                            fetches.incrementAndGet();
                            return sink.asMono();
                        },
                        clock,
                        TTL,
                        REFETCH_INTERVAL);

        List<CompletableFuture<RSAKey>> lookups = new ArrayList<>(50);
        for (int i = 0; i < 50; i++) {
            lookups.add(cache.find(KEY_1.getKeyID()).toFuture());
        }
        assertThat(fetches.get()).isEqualTo(1);

        sink.tryEmitValue(Map.of(KEY_1.getKeyID(), KEY_1));

        for (CompletableFuture<RSAKey> lookup : lookups) {
            assertThat(lookup.get(2, TimeUnit.SECONDS)).isEqualTo(KEY_1);
        }
        assertThat(fetches.get()).isEqualTo(1);
    }

    @Test
    void lookupsFromManyThreadsShareOneFetch() throws Exception {
        int threads = 16;
        int rounds = 500;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < rounds; round++) {
                var fetches = new AtomicInteger();
                Sinks.One<Map<String, RSAKey>> sink = Sinks.one();
                var cache =
                        new JwksCache(
                                () -> {
                                    fetches.incrementAndGet();
                                    return sink.asMono();
                                },
                                new MutableClock(START),
                                TTL,
                                REFETCH_INTERVAL);
                var barrier = new CyclicBarrier(threads);

                List<Future<CompletableFuture<RSAKey>>> started = new ArrayList<>(threads);
                for (int i = 0; i < threads; i++) {
                    started.add(
                            pool.submit(() -> {
                                barrier.await(5, TimeUnit.SECONDS);
                                return cache.find(KEY_1.getKeyID()).toFuture();
                            }));
                }
                List<CompletableFuture<RSAKey>> lookups = new ArrayList<>(threads);
                for (Future<CompletableFuture<RSAKey>> lookup : started) {
                    lookups.add(lookup.get(5, TimeUnit.SECONDS));
                }
                // The source has not answered yet, so every lookup must be waiting on one fetch.
                assertThat(fetches.get()).as("fetches in round %d", round).isEqualTo(1);

                sink.tryEmitValue(Map.of(KEY_1.getKeyID(), KEY_1)).orThrow();
                for (CompletableFuture<RSAKey> lookup : lookups) {
                    assertThat(lookup.get(5, TimeUnit.SECONDS)).isEqualTo(KEY_1);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void cancelledCallerDoesNotBreakOthers() {
        var clock = new MutableClock(START);
        var fetches = new AtomicInteger();
        Sinks.One<Map<String, RSAKey>> sink = Sinks.one();
        var cache =
                new JwksCache(
                        () -> {
                            fetches.incrementAndGet();
                            return sink.asMono();
                        },
                        clock,
                        TTL,
                        REFETCH_INTERVAL);

        Disposable first = cache.find(KEY_1.getKeyID()).subscribe();

        StepVerifier.create(cache.find(KEY_1.getKeyID()))
                .then(() -> {
                    assertThat(fetches.get()).isEqualTo(1);
                    first.dispose();
                    sink.tryEmitValue(Map.of(KEY_1.getKeyID(), KEY_1));
                })
                .expectNext(KEY_1)
                .verifyComplete();

        assertThat(fetches.get()).isEqualTo(1);
    }
}
