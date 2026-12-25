package local.halo.neteasemusic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Set;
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

    @BeforeEach
    void init(@TempDir Path directory) {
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
