package local.halo.neteasemusic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

class PublicationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static MusicArchive sample() {
        var songs = IntStream.rangeClosed(1, 16)
                .mapToObj(i -> new MusicArchive.Track(
                        i, String.valueOf(100 + i), "Track " + i, "Artist", 10L, "https://p1.music.126.net/album"))
                .toList();
        return MusicArchive.empty()
                .merge(
                        new MusicArchive.Batch(
                                "verified",
                                "1",
                                Map.of(),
                                new MusicArchive.Profile("private-name", "private-avatar", 8, 205L),
                                songs,
                                List.of(),
                                List.of(
                                        new MusicArchive.Playlist("1", "Creator", true, 3L, "cover"),
                                        new MusicArchive.Playlist("2", "Follower", false, 10L, null)),
                                List.of("101", "909")),
                        123L,
                        "manual");
    }

    private PublicMusic source(MusicArchive archive) {
        var store = mock(AccountStore.class);
        var account = new AccountStore.Credential("1", "hidden", "private-cookie", 1234L, false, archive);
        when(store.read()).thenReturn(Mono.just(new AccountStore.Snapshot(null, account)));
        return new PublicMusic(store, mock(HistoryStore.class));
    }

    @Test
    void migratesLegacyWeekWithoutExposingNewData() {
        var original = JSON.writeValueAsString(sample());
        var tree = (tools.jackson.databind.node.ObjectNode) JSON.readTree(original);
        tree.remove("visibility");
        tree.put("publishWeek", true);
        var restored = JSON.treeToValue(tree, MusicArchive.class);
        var service = source(restored);
        assertThat(service.read(PublicMusic.Output.PAGE).block()).isNull();
        assertThat(restored.visibility().api()).containsExactlyInAnyOrder("week", "playCounts");
        assertThat(restored.visibility().finder())
                .isEqualTo(restored.visibility().api());
        assertThat(restored.week().data()).hasSize(16);
        assertThatThrownBy(() -> new Visibility(Set.of("unknown"), Set.of(), Set.of()))
                .hasMessage("settings");
    }

    @Test
    void independentChannelsNeverReceivePrivateRows() {
        var scopes = new Visibility(
                Set.of("week", "created"), Set.of("level", "collected", "likeCount"), Set.of("all", "likes"));
        var service = source(sample().settings(60, scopes));
        var api = WebTestClient.bindToRouterFunction(new PublicEndpoint(service).endpoint())
                .build();
        var finder = new MusicFinderImpl(service);
        var page = service.read(PublicMusic.Output.PAGE).block();
        assertThat(page.week().tracks().getFirst().playCount()).isNull();
        assertThat(page.week().tracks().getFirst().cover()).isNull();
        assertThat(page.profile()).isNull();
        assertThat(page.created().items()).hasSize(1);
        assertThat(page.collected()).isNull();
        assertThat(finder.getProfile().block()).isNull();
        assertThat(finder.getTopTracks("week").block()).isNull();
        assertThat(finder.getTopTracks("all").block().tracks()).isEmpty();
        var liked = finder.getLikedTracks(1, 10).block();
        assertThat(liked.tracks().getFirst().title()).isEqualTo("Track 1");
        assertThat(liked.tracks().getLast().songId()).isEqualTo("909");
        assertThat(JSON.writeValueAsString(liked)).doesNotContain("private", "playCount", "rank", "cover");
        api.get()
                .uri("/profile")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.level")
                .isEqualTo(8)
                .jsonPath("$.likeCount")
                .isEqualTo(2)
                .jsonPath("$.nickname")
                .doesNotExist()
                .jsonPath("$.listenSongs")
                .doesNotExist();
        api.get()
                .uri("/playlists?type=collected")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.total")
                .isEqualTo(1)
                .jsonPath("$.items[0].title")
                .isEqualTo("Follower");
        for (String route : List.of("/tracks/liked", "/playlists?type=created", "/tracks/top?period=week")) {
            api.get().uri(route).exchange().expectStatus().isNotFound();
        }
        for (String route : List.of(
                "/tracks/top?size=0", "/tracks/liked?page=-1", "/playlists?size=101", "/tracks/top?period=month")) {
            api.get().uri(route).exchange().expectStatus().isBadRequest();
        }
    }

    @Test
    void pagingPreservesGlobalRanksAndRejectsHiddenTabs() {
        var view = PublicMusic.project(sample(), Set.of("week", "playCounts", "created", "artwork"));
        var page = MusicPageRouter.page(view, null, null, 2, 1);
        assertThat(page.songs().tracks()).hasSize(4);
        assertThat(page.songs().tracks().getFirst().rank()).isEqualTo(13);
        assertThat(page.songs().tracks().getFirst().playCount()).isEqualTo(10L);
        assertThat(page.songPager().previous()).contains("page=1", "group=created");
        assertThat(page.songPager().next()).isNull();
        assertThat(MusicPageRouter.page(view, "liked", "created", 1, 1)).isNull();
        assertThat(MusicPageRouter.page(view, "week", "collected", 1, 1)).isNull();
        assertThat(MusicPageRouter.page(view, null, null, 3, 1)).isNull();
        assertThat(view.playlists("created", 2, 1).items()).isEmpty();
        assertThat(view.top("week", 1, 101)).isNull();
    }

    @Test
    void revocationClearsOnlyAffectedGrantsAndFutureSyncDoesNotReopenThem() {
        var grants = Set.of("nickname", "created", "week", "all", "playCounts", "likes", "likeCount");
        var initial = sample().settings(30, new Visibility(grants, grants, grants));
        var failed = initial.merge(MusicArchive.Batch.failure("timeout"), 222, "auto");
        assertThat(failed.visibility()).isEqualTo(initial.visibility());
        var denied = failed.merge(
                new MusicArchive.Batch(
                        "verified",
                        "1",
                        Map.of("week", "denied", "likes", "denied", "playlists", "denied"),
                        null,
                        null,
                        List.of(),
                        null,
                        null),
                333,
                "auto");
        assertThat(denied.visibility().page()).containsExactlyInAnyOrder("nickname", "all", "playCounts");
        assertThat(denied.visibility().api()).isEqualTo(denied.visibility().page());
        assertThat(denied.visibility().finder()).isEqualTo(denied.visibility().page());
        var next = denied.merge(
                new MusicArchive.Batch(
                        "verified", "1", Map.of(), null, sample().week().data(), List.of(), List.of(), List.of()),
                444,
                "auto");
        assertThat(next.week().data()).isNotEmpty();
        assertThat(next.visibility()).isEqualTo(denied.visibility());
    }

    @Test
    void zeroDataAndBrokenStorageStayClosed() {
        var service = source(
                MusicArchive.empty().settings(0, new Visibility(Set.of("week"), Set.of("level"), Set.of("likes"))));
        for (var output : PublicMusic.Output.values())
            assertThat(service.read(output).block()).isNull();
        var store = mock(AccountStore.class);
        when(store.read()).thenReturn(Mono.error(new IllegalStateException("unavailable")));
        assertThat(new PublicMusic(store, mock(HistoryStore.class))
                        .read(PublicMusic.Output.PAGE)
                        .block())
                .isNull();
    }
}
