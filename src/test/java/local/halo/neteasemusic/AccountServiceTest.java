package local.halo.neteasemusic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.app.extension.Secret;
import tools.jackson.databind.json.JsonMapper;

class AccountServiceTest {
    private static final String KEY = "21".repeat(32);
    private static final String COOKIE = "test-only-cookie";
    private final AtomicReference<Secret> row = new AtomicReference<>();
    private final ReactiveExtensionClient client = mock(ReactiveExtensionClient.class);
    private final LoginBridge bridge = mock(LoginBridge.class);
    private final AccountStore store = new AccountStore(client) {
        @Override
        Mono<String> key() {
            return Mono.just(KEY);
        }
    };

    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path directory;

    private HistoryStore history;
    private AccountService service;
    private SyncService sync;
    private final PublicMusic music = new PublicMusic(store, mock(HistoryStore.class));
    private final MusicFinder finder = new MusicFinderImpl(music);

    @Test
    void weeklyApiOnlyReturnsLocalPublicFieldsAndNeverStartsAnotherSync() {
        bind();
        var api = WebTestClient.bindToRouterFunction(new PublicEndpoint(music).endpoint())
                .build();
        when(bridge.sync(eq("12345678"), eq(COOKIE), anyBoolean())).thenReturn(Mono.just(batch("Demo")));
        sync.manual("1").block();
        api.get().uri("/tracks/top?period=week").exchange().expectStatus().isNotFound();
        sync.configure("2", "0", "true").block();
        api.get()
                .uri("/tracks/top?period=week")
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("Cache-Control", "no-store")
                .expectBody()
                .jsonPath("$.tracks[0].title")
                .isEqualTo("Demo")
                .jsonPath("$.tracks[0].id")
                .doesNotExist()
                .jsonPath("$.profile")
                .doesNotExist();
        api.get().uri("/tracks/top?period=all").exchange().expectStatus().isNotFound();
        when(bridge.check(COOKIE)).thenReturn(Mono.just(verified("12345678")));
        service.check("3").block();
        assertThat(sync.status().block().archive().week().data().getFirst().title())
                .isEqualTo("Demo");
        service.unbind("4").block();
        api.get().uri("/tracks/top?period=week").exchange().expectStatus().isNotFound();
        verify(bridge, times(1)).sync(eq("12345678"), eq(COOKIE), anyBoolean());
    }

    private MusicArchive.Batch batch(String title) {
        return new MusicArchive.Batch(
                "verified",
                "12345678",
                Map.of(),
                new MusicArchive.Profile("fixture", null, 5, 100L),
                List.of(new MusicArchive.Track(1, "777", title, "artist", null, null)),
                List.of(),
                List.of(),
                List.of("777"));
    }

    @Test
    void manualAndScheduledSnapshotsRestoreAndFinderOnlyReadsOptedInFields() {
        bind();
        when(bridge.sync(eq("12345678"), eq(COOKIE), anyBoolean()))
                .thenReturn(Mono.just(batch("A")))
                .thenReturn(Mono.just(batch("B")));
        var scheduled = sync.scheduled();
        var initial = sync.manual("1").block();
        assertThat(initial.archive().week().data().getFirst().title()).isEqualTo("A");
        assertThat(finder.getTopTracks("week").block()).isNull();
        scheduled.block();
        verify(bridge, times(1)).sync(eq("12345678"), eq(COOKIE), anyBoolean());
        var snapshot = store.read().block();
        var archive = snapshot.credential().archive().settings(1, true).merge(batch("A"), 10, "manual");
        store.save(snapshot, snapshot.credential().withArchive(archive)).block();
        scheduled.block();
        scheduled.block();
        var restored = new SyncService(store, service, bridge, history).status().block();
        assertThat(restored.archive().source()).isEqualTo("auto");
        assertThat(restored.archive().week().data().getFirst().title()).isEqualTo("B");
        assertThat(restored.nextRun()).isEqualTo(restored.archive().lastAttempt() + 60000);
        assertThat(finder.getTopTracks("all").block()).isNull();
        var visible = JsonMapper.builder()
                .build()
                .writeValueAsString(finder.getTopTracks("week").block());
        assertThat(visible).contains("artist", "B").doesNotContain("\"777\"", "fixture", "nickname", COOKIE);
        verify(bridge, times(2)).sync(eq("12345678"), eq(COOKIE), anyBoolean());
        sync.configure("4", "0", "false").block();
        assertThat(finder.getTopTracks("week").block()).isNull();
        service.unbind("5").block();
        assertThat(sync.status().block().archive()).isNull();
    }

    @Test
    void oneRunAtATimeIncludingUnbindAndAuto() {
        bind();
        sync.configure("1", "1", "false").block();
        var pending = Sinks.<MusicArchive.Batch>one();
        when(bridge.sync(eq("12345678"), eq(COOKIE), anyBoolean())).thenReturn(pending.asMono());
        var task = sync.manual("2").toFuture();
        assertThat(sync.status().block().syncing()).isTrue();
        sync.scheduled().block();
        assertThatThrownBy(() -> sync.manual("2").block()).hasMessage("busy");
        assertThatThrownBy(() -> service.unbind("2").block()).hasMessage("busy");
        pending.tryEmitValue(batch("snapshot"));
        assertThat(task.join().syncing()).isFalse();
        verify(bridge, times(1)).sync(eq("12345678"), eq(COOKIE), anyBoolean());
        assertThatThrownBy(() -> sync.configure("2", "1", "true").block()).hasMessage("changed");
        assertThatThrownBy(() -> sync.configure("3", "3", "true").block()).hasMessage("settings");
    }

    @Test
    void expiryClearsTheArchiveAndCancelsPublication() {
        bind();
        when(bridge.sync(eq("12345678"), eq(COOKIE), anyBoolean()))
                .thenReturn(Mono.just(batch("A")))
                .thenReturn(Mono.just(new MusicArchive.Batch("invalid", null, null, null, null, null, null, null)));
        sync.configure("1", "1", "true").block();
        sync.manual("2").block();
        assertThat(finder.getTopTracks("week").block()).isNotNull();
        assertThat(sync.manual("3").block().account().phase()).isEqualTo("invalid");
        assertThat(sync.status().block().archive()).isNull();
        assertThat(store.read().block().credential().archive().minutes()).isZero();
        assertThat(finder.getTopTracks("week").block()).isNull();
        sync.scheduled().block();
        verify(bridge, times(2)).sync(eq("12345678"), eq(COOKIE), anyBoolean());
    }

    @Test
    void separateEmptyDeniedMalformedAndTransientResults() {
        var old = MusicArchive.empty().settings(15, true).merge(batch("A"), 100, "manual");
        var failed = old.merge(MusicArchive.Batch.failure("timeout"), 200, "auto");
        assertThat(failed.week().updatedAt()).isEqualTo(100);
        assertThat(failed.week().data()).isEqualTo(old.week().data());
        var mixed = new MusicArchive.Batch(
                "verified",
                "12345678",
                Map.of("playlists", "denied"),
                null,
                List.of(),
                List.of(),
                null,
                List.of("invalid"));
        var result = failed.merge(mixed, 300, "auto");
        assertThat(result.week().updatedAt()).isEqualTo(300);
        assertThat(result.week().data()).isEmpty();
        assertThat(result.playlists().data()).isNull();
        assertThat(result.profile().updatedAt()).isEqualTo(100);
        assertThat(result.likes().error()).isEqualTo("malformed");
        var revoked = old.merge(MusicArchive.Batch.failure("denied"), 400, "auto");
        assertThat(revoked.publishWeek()).isFalse();
        assertThat(revoked.week().data()).isNull();
    }

    @BeforeEach
    void setup() {
        history = new HistoryStore(store, directory);
        service = new AccountService(store, bridge, history);
        sync = new SyncService(store, service, bridge, history);
        when(client.fetch(Secret.class, AccountStore.NAME)).thenAnswer(i -> Mono.justOrEmpty(row.get()));
        when(client.create(any(Secret.class))).thenAnswer(i -> {
            Secret input = i.getArgument(0);
            input.getMetadata().setVersion(1L);
            assertThat(row.compareAndSet(null, input)).isTrue();
            return Mono.just(input);
        });
        when(client.update(any(Secret.class))).thenAnswer(i -> {
            Secret input = i.getArgument(0);
            input.getMetadata().setVersion(input.getMetadata().getVersion() + 1);
            row.set(input);
            return Mono.just(input);
        });
        when(client.delete(any(Secret.class))).thenAnswer(i -> Mono.just(row.getAndSet(null)));
        when(bridge.issue())
                .thenReturn(Mono.just(new LoginBridge.Reply(
                        "waiting", "upstream-key", "data:image/png;base64,YQ==", null, null, null)));
        when(bridge.poll("upstream-key")).thenReturn(Mono.just(verified("12345678")));
    }

    private LoginBridge.Reply verified(String uid) {
        return new LoginBridge.Reply("verified", null, null, uid, "fixture", COOKIE);
    }

    @Test
    void oldTabCannotPurgeAnotherBindingWithReusedVersion() {
        bind();
        row.get().getMetadata().setCreationTimestamp(java.time.Instant.ofEpochMilli(100));
        String old = service.status().block().revision();
        service.unbind(old).block();
        bind();
        row.get().getMetadata().setCreationTimestamp(java.time.Instant.ofEpochMilli(101));
        assertThatThrownBy(() -> service.unbind(old, "delete", "delete-history").block())
                .hasMessage("changed");
        assertThat(service.status().block().phase()).isEqualTo("bound");
    }

    @Test
    void scheduledSyncAndManualOverlapKeepOnlyNewTimestampKeys() {
        bind();
        long t = System.currentTimeMillis() - 5000;
        when(bridge.sync(eq("12345678"), eq(COOKIE), anyBoolean()))
                .thenReturn(Mono.just(ListeningHistoryTest.batch(t, t + 1)))
                .thenReturn(Mono.just(ListeningHistoryTest.batch(t + 1, t + 2)));
        sync.configure("1", "60", null).block();
        sync.scheduled().block();
        var first = sync.history("3", "1").block();
        assertThat(first.total()).isEqualTo(2);
        assertThat(first.added()).isEqualTo(2);
        sync.manual("3").block();
        var next = sync.history("4", "1").block();
        assertThat(next.total()).isEqualTo(3);
        assertThat(next.added()).isEqualTo(1);
        assertThat(next.rows()).extracting(ListeningHistory.Track::time).containsExactly(t + 2, t + 1, t);
        assertThatThrownBy(() -> sync.history("3", "1").block()).hasMessage("changed");
        assertThatThrownBy(() -> sync.history("4", "0").block()).hasMessage("settings");
    }

    @Test
    void statisticsUseOnlyLocalHistoryAndRejectSealedOrStaleReads() {
        seed();
        var revision = service.status().block().revision();
        var before = sync.history(revision, "1").block();
        assertThat(sync.artists(revision, "30d", null, "1").block().total()).isOne();
        assertThat(sync.daily(revision, before.today().substring(0, 7)).block().month())
                .isEqualTo(before.today().substring(0, 7));
        assertThat(sync.history(revision, "1").block().version()).isEqualTo(before.version());
        verify(bridge, times(1)).sync(eq("12345678"), eq(COOKIE), anyBoolean());
        assertThatThrownBy(() -> sync.daily("stale", null).block()).hasMessage("changed");
        when(bridge.check(COOKIE))
                .thenReturn(Mono.just(new LoginBridge.Reply("invalid", null, null, null, null, null)));
        var sealedRevision = service.check(revision).block().revision();
        assertThatThrownBy(() -> sync.artists(sealedRevision, "30d", null, "1").block())
                .hasMessage("changed");
        assertThatThrownBy(() -> sync.daily(sealedRevision, null).block()).hasMessage("changed");
    }

    @Test
    void calendarAndTrendDrillDownRequireLiveMatchingBinding() {
        seed();
        var before = sync.history("2", "1").block();
        var date = ListeningHistory.date(before.rows().getFirst().time()).toString();
        assertThat(sync.calendar("2", date.substring(0, 7)).block().version()).isEqualTo(before.version());
        assertThat(sync.trends("2", null, null, null).block().current().days()).hasSize(30);
        assertThat(sync.dayTracks("2", date, "1", Long.toString(before.version()))
                        .block()
                        .total())
                .isOne();
        assertThatThrownBy(() -> sync.calendar("stale", null).block()).hasMessage("changed");
        verify(bridge, times(1)).sync(eq("12345678"), eq(COOKIE), anyBoolean());
        when(bridge.check(COOKIE))
                .thenReturn(Mono.just(new LoginBridge.Reply("invalid", null, null, null, null, null)));
        var rev = service.check("2").block().revision();
        assertThatThrownBy(() -> sync.calendar(rev, null).block()).hasMessage("changed");
        assertThatThrownBy(() -> sync.dayTracks(rev, date, "1", null).block()).hasMessage("changed");
        assertThatThrownBy(() -> sync.trends(rev, null, null, null).block()).hasMessage("changed");
    }

    @Test
    void annualReportIsLocalAndFootprintsSurviveRestartButNotCrossAccountReads() {
        seed();
        assertThat(sync.annual("2", null).block().plays()).isOne();
        assertThatThrownBy(() -> sync.annual("stale", "2020").block()).hasMessage("changed");
        verify(bridge, times(0)).footprints(any(), any());
        var years = List.of(new ListeningHistory.Footprint("2020", 7L, 70L));
        when(bridge.footprints("12345678", COOKIE))
                .thenReturn(Mono.just(new LoginBridge.Years("verified", "12345678", years)))
                .thenReturn(Mono.just(new LoginBridge.Years("unavailable", null, null)))
                .thenReturn(Mono.just(new LoginBridge.Years("verified", "99", years)));
        sync.footprints("2").block();
        var restart = new SyncService(store, service, bridge, new HistoryStore(store, directory));
        assertThatThrownBy(() -> restart.footprints("2").block()).hasMessage("unavailable");
        assertThat(restart.annual("2", "2020").block().footprint()).isEqualTo(years.getFirst());
        assertThat(restart.annual("2", null).block().plays()).isOne();
        assertThatThrownBy(() -> restart.footprints("2").block()).hasMessage("changed");
        assertThatThrownBy(() -> restart.annual("3", "2020").block()).hasMessage("changed");
        assertThatThrownBy(() -> restart.footprints("3").block()).hasMessage("changed");
        verify(bridge, times(3)).footprints(any(), any());
    }

    private void seed() {
        bind();
        when(bridge.sync(eq("12345678"), eq(COOKIE), anyBoolean()))
                .thenReturn(Mono.just(ListeningHistoryTest.batch(System.currentTimeMillis() - 1000)));
        sync.manual("1").block();
        assertThat(sync.history("2", "1").block().total()).isEqualTo(1);
    }

    @Test
    void restartOfflineSyncAndMonthlyRetryKeepExistingData() throws Exception {
        seed();
        var restart = new HistoryStore(store, directory);
        var service2 = new AccountService(store, bridge, restart);
        var sync2 = new SyncService(store, service2, bridge, restart);
        assertThat(sync2.history("2", "1").block().rows().getFirst().title()).isEqualTo("Private Song");
        var file = java.nio.file.Files.list(directory);
        java.nio.file.Path path;
        try (file) {
            path = file.findFirst().orElseThrow();
        }
        assertThat(path.getFileName().toString()).doesNotContain("12345678");
        var bytes = java.nio.file.Files.readAllBytes(path);
        assertThat(new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1))
                .doesNotContain("Private Song", COOKIE);
        when(bridge.sync(eq("12345678"), eq(COOKIE), anyBoolean())).thenReturn(Mono.error(new IllegalStateException()));
        sync2.manual("2").block();
        var old = sync2.history("3", "1").block();
        assertThat(old.recentError()).isEqualTo("unavailable");
        assertThat(old.total()).isEqualTo(1);
        when(bridge.backfill("12345678", COOKIE, "2024-02")).thenReturn(Mono.error(new IllegalStateException()));
        assertThat(sync2.backfill("3", "2024-02").block().coverage().issues()).containsEntry("2024-02", "unavailable");
        bytes[bytes.length - 1] ^= 1;
        java.nio.file.Files.write(path, bytes);
        assertThatThrownBy(() -> sync2.history("3", "1").block()).hasMessage("storage");
        assertThatThrownBy(() -> sync2.retention("3", "0", "3", null).block()).hasMessage("storage");
        assertThat(java.nio.file.Files.readAllBytes(path)).isEqualTo(bytes);
    }

    @Test
    void invalidLoginSealsUntilSameAccountAuthorizesAndKeepsPublicationClosed() {
        seed();
        sync.configure("2", "60", "true").block();
        when(bridge.backfill("12345678", COOKIE, "2024-02"))
                .thenReturn(
                        Mono.just(new MusicArchive.Batch("verified", "999", Map.of(), null, null, null, null, null)));
        assertThatThrownBy(() -> sync.backfill("3", "2024-02").block()).hasMessage("changed");
        assertRevoked();
        assertThatThrownBy(() -> sync.history("4", "1").block()).hasMessage("changed");
        var qr = service.issue("owner", "4").block();
        service.poll("owner", qr.session()).block();
        assertThat(sync.history("5", "1").block().total()).isEqualTo(1);
        assertThat(sync.status().block().archive().visibility()).isEqualTo(Visibility.legacy(false));
        assertThat(sync.status().block().archive().minutes()).isZero();
    }

    @Test
    void explicitPurgeOnlyDeletesTheSelectedAccount() {
        seed();
        assertThatThrownBy(() -> service.unbind("2", "delete", null).block()).hasMessage("settings");
        assertThat(sync.history("2", "1").block().total()).isEqualTo(1);
        service.unbind("2").block();
        assertThatThrownBy(() -> sync.history("none", "1").block()).hasMessage("changed");
        when(bridge.poll("upstream-key")).thenReturn(Mono.just(verified("999")));
        var qr = service.issue("owner", "none").block();
        service.poll("owner", qr.session()).block();
        assertThat(sync.history("1", "1").block().total()).isZero();
        sync.retention("1", "180", "0", null).block();
        service.unbind("1", "delete", "delete-history").block();
        assertThat(history.page("999", 1).block().retention()).isEqualTo(90);
        when(bridge.poll("upstream-key")).thenReturn(Mono.just(verified("12345678")));
        bind();
        assertThat(sync.history("1", "1").block().total()).isEqualTo(1);
        service.unbind("1", "delete", "delete-history").block();
        bind();
        assertThat(sync.history("1", "1").block().recordedDays()).isZero();
    }

    @Test
    void sealedHistoryAgesWithoutLoginAndPermanentPolicySurvives() {
        seed();
        service.unbind("2").block();
        history.update("other", h -> {
                    h.configure(0, 0, false, java.time.LocalDate.now(ListeningHistory.ZONE));
                    h.collect(
                            ListeningHistoryTest.batch(System.currentTimeMillis() - 1),
                            "other",
                            System.currentTimeMillis(),
                            false);
                })
                .block();
        history.maintain(java.time.LocalDate.now(ListeningHistory.ZONE).plusYears(2))
                .block();
        assertThat(history.page("other", 1).block().total()).isEqualTo(1);
        bind();
        var page = sync.history("1", "1").block();
        assertThat(page.total()).isZero();
        assertThat(page.expiredDays()).isEqualTo(1);
    }

    private void bind() {
        var qr = service.issue("owner", "none").block();
        var status = service.poll("owner", qr.session()).block();
        var json = JsonMapper.builder().build();
        assertThat(json.writeValueAsString(qr)).doesNotContain("upstream-key");
        assertThat(json.writeValueAsString(status)).contains("bound", "5678").doesNotContain(COOKIE, "12345678");
        assertThat(row.get().getStringData().get("account-v1")).doesNotContain(COOKIE);
    }

    @Test
    void encryptionUsesUniqueNoncesAndRejectsTheWrongKey() {
        var account = new AccountStore.Credential("123", "fixture", COOKIE, 10, false);
        String envelope = AccountStore.encrypt(account, KEY);
        assertThat(envelope).isNotEqualTo(AccountStore.encrypt(account, KEY));
        assertThat(AccountStore.decrypt(envelope, KEY)).isEqualTo(account);
        assertThatThrownBy(() -> AccountStore.decrypt(envelope, "10".repeat(32)))
                .hasMessage("storage");
        assertThat(account.toString()).doesNotContain(COOKIE);
    }

    @Test
    void restoresOnRestartChecksIdentityAndRemovesSecret() {
        bind();
        var restarted = new AccountService(store, bridge, history);
        assertThat(restarted.status().block().phase()).isEqualTo("bound");
        when(bridge.check(COOKIE)).thenReturn(Mono.just(verified("12345678")));
        assertThat(restarted.check("1").block().revision()).isEqualTo("2");
        assertThatThrownBy(() -> restarted.unbind("1").block()).hasMessage("changed");
        assertThat(restarted.unbind("2").block().phase()).isEqualTo("unbound");
        assertThat(row.get()).isNull();
    }

    @Test
    void anotherOwnerCannotReadTheQrAndOldOrCancelledAttemptsCannotBind() {
        var first = service.issue("owner", "none").block();
        assertThatThrownBy(() -> service.poll("other", first.session()).block()).hasMessage("expired");
        assertThatThrownBy(() -> service.issue("other", "none").block()).hasMessage("busy");
        var next = service.issue("owner", "none").block();
        assertThatThrownBy(() -> service.poll("owner", first.session()).block()).hasMessage("expired");
        service.cancel("owner", next.session()).block();
        assertThatThrownBy(() -> service.poll("owner", next.session()).block()).hasMessage("expired");
        assertThat(row.get()).isNull();
    }

    @Test
    void refusesAccountSwitchOrLoginWithoutCredential() {
        bind();
        var attempt = service.issue("owner", "1").block();
        when(bridge.poll("upstream-key")).thenReturn(Mono.just(verified("22222222")));
        assertThatThrownBy(() -> service.poll("owner", attempt.session()).block())
                .hasMessage("different");
        assertThat(store.read().block().credential().uid()).isEqualTo("12345678");
        var next = service.issue("owner", "1").block();
        when(bridge.poll("upstream-key"))
                .thenReturn(Mono.just(new LoginBridge.Reply("verified", null, null, "12345678", "", "")));
        assertThatThrownBy(() -> service.poll("owner", next.session()).block()).hasMessage("verification");
        assertThat(store.read().block().credential().cookie()).isEqualTo(COOKIE);
    }

    @Test
    void transientFailurePreservesCredentialsButExplicitExpiryClearsThem() {
        bind();
        when(bridge.check(COOKIE)).thenReturn(Mono.error(new AccountService.Failure("unavailable")));
        assertThatThrownBy(() -> service.check("1").block()).hasMessage("unavailable");
        assertThat(store.read().block().credential().cookie()).isEqualTo(COOKIE);
        when(bridge.check(COOKIE))
                .thenReturn(Mono.just(new LoginBridge.Reply("invalid", null, null, null, null, null)));
        assertThat(service.check("1").block().phase()).isEqualTo("invalid");
        assertThat(store.read().block().credential().cookie()).isEmpty();
        var attempt = service.issue("owner", "2").block();
        assertThat(service.poll("owner", attempt.session()).block()).isInstanceOf(AccountService.Account.class);
        assertThat(service.status().block().phase()).isEqualTo("bound");
    }

    @Test
    void checkingAnExistingCredentialForAnotherUserRevokesAllAccess() {
        bind();
        when(bridge.sync(eq("12345678"), eq(COOKIE), anyBoolean())).thenReturn(Mono.just(batch("A")));
        sync.configure("1", "1", "true").block();
        sync.manual("2").block();
        assertThat(finder.getTopTracks("week").block()).isNotNull();
        when(bridge.check(COOKIE)).thenReturn(Mono.just(verified("999")));
        assertThat(service.check("3").block().phase()).isEqualTo("invalid");
        assertRevoked();
    }

    @Test
    void syncRejectsAnInconsistentIdentityAndStopsScheduling() {
        bind();
        when(bridge.sync(eq("12345678"), eq(COOKIE), anyBoolean()))
                .thenReturn(Mono.just(batch("A")))
                .thenReturn(Mono.just(new MusicArchive.Batch("different", null, null, null, null, null, null, null)));
        sync.configure("1", "1", "true").block();
        sync.manual("2").block();
        assertThat(sync.manual("3").block().account().phase()).isEqualTo("invalid");
        assertRevoked();
        sync.scheduled().block();
        verify(bridge, times(2)).sync(eq("12345678"), eq(COOKIE), anyBoolean());
    }

    private void assertRevoked() {
        var saved = store.read().block().credential();
        assertThat(saved.uid()).isEqualTo("12345678");
        assertThat(saved.cookie()).isEmpty();
        assertThat(saved.archive()).isEqualTo(MusicArchive.empty());
        assertThat(sync.status().block().archive()).isNull();
        assertThat(finder.getTopTracks("week").block()).isNull();
    }

    @Test
    void anOlderConsoleCannotOverwriteGranularVisibility() {
        bind();
        var fields = new Visibility(Set.of("week"), Set.of("level"), Set.of());
        sync.visibility("1", fields).block();
        assertThatThrownBy(() -> sync.configure("2", "15", "true").block()).hasMessage("changed");
        assertThatThrownBy(() -> sync.configure("2", "15", "false").block()).hasMessage("changed");
        assertThat(sync.configure("2", "15", null).block().archive().visibility())
                .isEqualTo(fields);
    }

    @Test
    void stoppingThePluginCancelsThePendingQr() {
        var qr = service.issue("owner", "none").block();
        assertThat(service.authorizing()).isTrue();
        service.destroy();
        assertThat(service.authorizing()).isFalse();
        assertThatThrownBy(() -> service.poll("owner", qr.session()).block()).hasMessage("expired");
        assertThat(row.get()).isNull();
    }

    @Test
    void unreadableSecretIsNotSilentlyOverwritten() {
        bind();
        row.get().setStringData(java.util.Map.of("account-v1", "invalid"));
        assertThat(service.status().block().phase()).isEqualTo("locked");
        assertThatThrownBy(() -> service.issue("owner", "1").block()).hasMessage("configuration");
        assertThat(service.unbind("1").block().phase()).isEqualTo("unbound");
    }
}
