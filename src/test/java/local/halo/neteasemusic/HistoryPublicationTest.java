package local.halo.neteasemusic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

class HistoryPublicationTest {
    private final AccountStore store = mock(AccountStore.class);
    private final AtomicReference<AccountStore.Snapshot> state = new AtomicReference<>();
    private final String today = LocalDate.now(ListeningHistory.ZONE).toString();
    private static final Set<String> none = Set.of();
    private static final Set<String> all =
            Set.of("recent", "playTime", "dayTracks", "artists", "daily", "calendar", "trends", "annual");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private PublicMusic music;
    private MusicFinder finder;
    private HistoryStore history;
    private WebTestClient api;
    private Path root;

    @BeforeEach
    void init(@TempDir Path directory) {
        root = directory;
        when(store.read()).thenReturn(Mono.fromSupplier(state::get));
        when(store.key()).thenReturn(Mono.just("45".repeat(32)));
        history = new HistoryStore(store, directory);
        music = new PublicMusic(store, history);
        finder = new MusicFinderImpl(music);
        api = WebTestClient.bindToRouterFunction(new PublicEndpoint(music).endpoint())
                .build();
        long now = System.currentTimeMillis();
        history.update("42", h -> h.collect(ListeningHistoryTest.batch(now, now - 1), "private-binding", now, false))
                .block();
    }

    private void grant(Set<String> page, Set<String> api, Set<String> finder) {
        var v = new Visibility(page, api, finder);
        state.set(new AccountStore.Snapshot(
                null,
                new AccountStore.Credential(
                        "42",
                        "hidden",
                        "private-cookie",
                        0,
                        false,
                        MusicArchive.empty().settings(0, v),
                        "binding-v1")));
    }

    private boolean available(PublicListening h, String key) {
        return switch (key) {
            case "recent" -> h.recent(1, 10) != null;
            case "dayTracks" -> h.dayTracks(today, 1, 10) != null;
            case "daily" -> h.daily(today) != null;
            case "artists" -> h.artists("90d", null, 1) != null;
            case "annual" -> h.annual(null) != null;
            case "calendar" -> h.calendar(null, "plays") != null;
            case "trends" -> h.trends(null, null, "music") != null;
            default -> false;
        };
    }

    @Test
    void everySingleSwitchIsIsolatedByOutputAndResource() {
        for (var target : PublicMusic.Output.values())
            for (var key : all) {
                var field = Set.of(key);
                grant(
                        target == PublicMusic.Output.PAGE ? field : none,
                        target == PublicMusic.Output.API ? field : none,
                        target == PublicMusic.Output.FINDER ? field : none);
                for (var output : PublicMusic.Output.values()) {
                    for (var resource : PublicListening.SECTIONS) {
                        boolean expected = output == target && key.equals(resource);
                        assertThat(music.listening(output, resource, h -> available(h, resource))
                                        .defaultIfEmpty(false)
                                        .block())
                                .isEqualTo(expected);
                    }
                }
                assertThat(music.page((view, h) -> true).defaultIfEmpty(false).block())
                        .isEqualTo(target == PublicMusic.Output.PAGE && !key.equals("playTime"));
            }
    }

    @Test
    void recentAndDayTimeDependOnTheSameOutputAndDisappearTogetherOnRevocation() {
        grant(Set.of("recent"), Set.of("dayTracks", "playTime"), Set.of("recent", "dayTracks"));
        assertThat(music.page((v, h) -> h.recent(1, 1))
                        .block()
                        .tracks()
                        .getFirst()
                        .playedAt())
                .isNull();
        api.get().uri("/recent").exchange().expectStatus().isNotFound();
        api.get()
                .uri("/day-tracks?date=" + today)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.tracks[0].playedAt")
                .exists()
                .jsonPath("$.tracks[0].id")
                .doesNotExist();
        assertThat(JSON.writeValueAsString(finder.getRecent(1, 2).block()))
                .doesNotContain("playedAt", "binding", "private-cookie", "time", today);
        assertThat(finder.getDayTracks(today, 1, 2).block().tracks().getFirst().playedAt())
                .isNull();
        grant(none, Set.of("recent"), all);
        api.get()
                .uri("/recent?page=2&size=1")
                .exchange()
                .expectBody()
                .jsonPath("$.tracks[0].playedAt")
                .doesNotExist()
                .jsonPath("$.tracks[0].title")
                .isEqualTo("Private Song");
        assertThat(finder.getRecent(1, 1).block().tracks().getFirst().playedAt())
                .contains("+08:00");
        grant(none, none, none);
        assertThat(finder.getRecent(1, 1).block()).isNull();
        api.get().uri("/recent").exchange().expectStatus().isNotFound();
    }

    @Test
    void reportsNeverExposePrivateOrDailyDataAndRejectInvalidPublicQueries() {
        grant(all, all, all);
        for (var path : Set.of(
                "/recent?size=0",
                "/day-tracks?date=2025-02-29",
                "/artists?period=all",
                "/daily?date=1999-01-01",
                "/calendar?period=2012-13",
                "/trends?metric=token",
                "/trends?from=2024-01-01",
                "/annual?year=2100")) {
            api.get().uri(path).exchange().expectStatus().isBadRequest();
        }
        assertThat(finder.getAnnual("bad").block()).isNull();
        assertThat(finder.getCalendar("2019-00", "music").block()).isNull();
        assertThat(finder.getArtists("history", null, 1).block().total()).isOne();
        assertThat(finder.getDaily(today).block().recordedPlays()).isPositive();
        for (var result : java.util.List.of(
                finder.getCalendar(null, "plays").block(),
                finder.getTrends(null, null, "music").block(),
                finder.getAnnual(null).block())) {
            assertThat(JSON.writeValueAsString(result))
                    .doesNotContain(
                            "Private Song",
                            "playedAt",
                            "cookie",
                            "binding",
                            "musicDurationRaw",
                            "recentIssue",
                            "hours",
                            "availableYears",
                            "footprintsAt",
                            "title",
                            "reportIssues");
        }
    }

    @Test
    void storageFaultOnlyVisibleToAuthorizedCallersAndNeverFallsBackToCachedData() throws Exception {
        grant(all, all, all);
        api.get()
                .uri("/recent")
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("Cache-Control", "no-store");
        Path file;
        try (var files = Files.list(root)) {
            file = files.findFirst().orElseThrow();
        }
        var bytes = Files.readAllBytes(file);
        Files.writeString(file, "damaged");
        for (String path : Set.of("/recent", "/annual", "/artists", "/daily", "/calendar", "/trends", "/day-tracks")) {
            api.get()
                    .uri(path)
                    .exchange()
                    .expectStatus()
                    .isEqualTo(503)
                    .expectHeader()
                    .valueEquals("Cache-Control", "no-store")
                    .expectBody()
                    .isEmpty();
        }
        assertThat(finder.getRecent(1, 1).block()).isNull();
        assertThat(music.page((v, h) -> h.recent(1, 1)).block()).isNull();
        grant(none, none, none);
        api.get().uri("/recent?size=0").exchange().expectStatus().isNotFound();
        state.set(AccountStore.Snapshot.EMPTY);
        api.get().uri("/recent").exchange().expectStatus().isNotFound();
        grant(all, all, all);
        Files.write(file, bytes);
        api.get().uri("/recent?size=0").exchange().expectStatus().isBadRequest();
        assertThat(finder.getRecent(1, 1).block().total()).isEqualTo(2);
        Files.delete(file);
        assertThat(finder.getRecent(1, 1).block().total()).isZero();
    }

    @Test
    void revocationRebindingAndRetentionChangesCannotPublishInFlightResults() throws Exception {
        for (var output : PublicMusic.Output.values()) {
            for (var change : java.util.List.of("revoke", "rebind", "switch", "expire", "retention")) {
                grant(all, all, all);
                long now = System.currentTimeMillis();
                history.update("42", h -> {
                            h.retention = 90;
                            h.collect(ListeningHistoryTest.batch(now - 40L * 86400000), "old", now, false);
                        })
                        .block();
                var started = new CountDownLatch(1);
                var release = new CountDownLatch(1);
                java.util.function.Function<PublicListening, MusicFinder.Plays> select = h -> {
                    var result = h.recent(1, 10);
                    started.countDown();
                    try {
                        if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("write blocked");
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                    return result;
                };
                var reading = (output == PublicMusic.Output.PAGE
                                ? music.page((v, h) -> select.apply(h))
                                : music.listening(output, "recent", select))
                        .toFuture();
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                    var a = state.get().credential();
                    switch (change) {
                        case "revoke" -> grant(none, none, none);
                        case "rebind", "switch" ->
                            state.set(new AccountStore.Snapshot(
                                    null,
                                    new AccountStore.Credential(
                                            "switch".equals(change) ? "99" : "42",
                                            "new",
                                            "dummy",
                                            0,
                                            false,
                                            a.archive(),
                                            "next")));
                        case "expire" -> state.set(new AccountStore.Snapshot(null, a.invalidate(now)));
                        case "retention" ->
                            history.update("42", h -> h.configure(30, h.version, true, ListeningHistory.date(now)))
                                    .block(java.time.Duration.ofSeconds(4));
                    }
                } finally {
                    release.countDown();
                }
                assertThat(reading.get(5, TimeUnit.SECONDS))
                        .as("%s %s", output, change)
                        .isNull();
                if (change.equals("retention"))
                    assertThat(finder.getRecent(1, 10).block().total()).isEqualTo(2);
            }
        }
    }

    @Test
    void aWriteDuringTheFinalAccountCheckAlsoSuppressesAnOldResponse() {
        grant(all, all, all);
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        when(store.read()).thenReturn(Mono.fromSupplier(() -> {
            if (reads.incrementAndGet() == 2) history.invalidate();
            return state.get();
        }));
        assertThat(finder.getRecent(1, 1).block()).isNull();
        assertThat(reads.get()).isEqualTo(2);
        assertThat(finder.getRecent(1, 1).block().total()).isEqualTo(2);
    }

    @Test
    void expiredOrChangedAccountsFailClosedEvenDuringARead() {
        grant(all, all, all);
        var prior = state.get();
        var invalid = new AccountStore.Snapshot(null, prior.credential().invalidate(System.currentTimeMillis()));
        state.set(invalid);
        assertThat(finder.getAnnual(null).block()).isNull();
        assertThat(music.page((v, h) -> true).block()).isNull();
        state.set(prior);
        assertThat(music.listening(PublicMusic.Output.API, "recent", h -> {
                            state.set(invalid);
                            return h.recent(1, 10);
                        })
                        .block())
                .isNull();
        state.set(prior);
        when(store.key()).thenReturn(Mono.error(new IllegalStateException()));
        assertThat(finder.getRecent(1, 1).block()).isNull();
    }
}
