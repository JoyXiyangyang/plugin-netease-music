package local.halo.neteasemusic;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class HistoryCacheTest {
    private final AccountStore accounts = mock(AccountStore.class);
    private final Clock clock = mock(Clock.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2025-12-31T15:59:59Z"));
    private final String key = "34".repeat(32);

    @TempDir
    Path root;

    private HistoryStore store;

    @BeforeEach
    void setup() {
        when(accounts.key()).thenReturn(Mono.just(key));
        when(clock.withZone(ListeningHistory.ZONE)).thenReturn(clock);
        when(clock.getZone()).thenReturn(ListeningHistory.ZONE);
        when(clock.instant()).thenAnswer(i -> now.get());
        store = new HistoryStore(accounts, root, clock, 1024 * 1024);
        long end = now.get().toEpochMilli();
        store.update("1", h -> h.collect(ListeningHistoryTest.batch(end, end - 89L * 86400000), "a", end, false))
                .block();
    }

    private List<ListeningHistory.Track> recent(HistoryStore source) {
        return source.statistics("1", "a", s -> s.tracks(null)).block();
    }

    @Test
    void simultaneousColdReadersShareOnlyAnImmutableIndexAndWritesInvalidateIt() {
        var readers = Flux.range(0, 50)
                .flatMap(i -> store.statistics("1", "a", s -> s.tracks(null)), 50)
                .collectList()
                .block();
        var first = readers.getFirst();
        assertThat(readers).hasSize(50).allMatch(value -> value == first);
        assertThatThrownBy(first::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(first.getFirst().artists()::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThat(store.statistics("1", "a", s -> s.tracks(LocalDate.of(2025, 12, 31)))
                        .block())
                .hasSize(1);
        assertThat(store.statistics("1", "b", s -> s.tracks(null)).block()).isNotSameAs(first);
        assertThat(store.statistics("2", "a", s -> s.tracks(null)).block()).isEmpty();
        var restored = recent(store);
        store.update(
                        "1",
                        h -> h.replaceFootprints(
                                List.of(new ListeningHistory.Footprint("2025", 55L, null)),
                                now.get().toEpochMilli()))
                .block();
        assertThat(recent(store)).isNotSameAs(restored);
        var previous = recent(store);
        store.update(
                        "1",
                        h -> h.mergeReport(
                                java.time.YearMonth.of(2025, 11),
                                null,
                                "limited",
                                "a",
                                now.get().toEpochMilli()))
                .block();
        assertThat(recent(store)).isNotSameAs(previous);
        store.remove("1").block();
        assertThat(recent(store)).isEmpty();
    }

    @Test
    void midnightExpiresDetailsBeforeMaintenanceAndKeepsAggregates() {
        assertThat(recent(store)).hasSize(2);
        now.updateAndGet(t -> t.plusSeconds(1));
        assertThat(recent(store)).hasSize(1);
        var expired = store.statistics("1", "a", s -> s.insights().details("2025-10-03", "1", null))
                .block();
        assertThat(expired.expired()).isTrue();
        assertThat(expired.rows()).isEmpty();
        store.maintain(LocalDate.now(clock)).block();
        assertThat(recent(store)).hasSize(1);
        assertThat(store.page("1", 1).block().recordedDays()).isEqualTo(2);
    }

    @Test
    void oversizeReadsAreTransientAndReplacementOrLossOfKeyCannotReturnOldData() throws Exception {
        var small = new HistoryStore(accounts, root, clock, 1);
        assertThat(recent(small)).hasSize(2).isNotSameAs(recent(small));
        var first = recent(store);
        Path path;
        try (var paths = Files.list(root)) {
            path = paths.findFirst().orElseThrow();
        }
        var replacement = Files.copy(path, root.resolve("copy"), StandardCopyOption.COPY_ATTRIBUTES);
        Files.move(replacement, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        assertThat(recent(store)).isNotSameAs(first);
        when(accounts.key()).thenReturn(Mono.error(new AccountService.Failure("configuration")));
        assertThatThrownBy(() -> recent(store)).hasMessage("configuration");
        when(accounts.key()).thenReturn(Mono.just("35".repeat(32)));
        assertThat(recent(store)).isEmpty();
        when(accounts.key()).thenReturn(Mono.just(key));
        assertThat(recent(store)).hasSize(2);
    }
}
