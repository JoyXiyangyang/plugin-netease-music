package local.halo.neteasemusic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.server.ServerRequest;

class MusicJournalTest {
    @Test
    void missingAndLimitedDaysBreakBothLineAndAreaButZeroRemainsVisible() {
        var history = mock(PublicListening.class);
        var request = mock(ServerRequest.class);
        when(history.today()).thenReturn(LocalDate.of(2026, 4, 7));
        when(request.queryParam("days")).thenReturn(Optional.of("7"));
        when(request.queryParam("metric")).thenReturn(Optional.of("plays"));
        when(request.queryParam("month")).thenReturn(Optional.of("2025-02"));
        when(history.calendar("2025-02", "plays"))
                .thenReturn(new MusicFinder.Series("2025-02-01", "2025-02-28", "plays", 4, List.of(), ""));
        var points = List.of(
                new MusicFinder.Point("2026-04-01", 0, false, false),
                new MusicFinder.Point("2026-04-02", 65, false, false),
                new MusicFinder.Point("2026-04-03", null, false, true),
                new MusicFinder.Point("2026-04-04", 100, false, false),
                new MusicFinder.Point("2026-04-05", null, false, false),
                new MusicFinder.Point("2026-04-06", 28, false, false),
                new MusicFinder.Point("2026-04-07", 17, true, false));
        when(history.trends("2026-04-01", "2026-04-07", "plays"))
                .thenReturn(new MusicFinder.Series("2026-04-01", "2026-04-07", "plays", 100, points, ""));

        var journal = MusicJournal.build(history, request);
        assertThat(journal.month()).isEqualTo("2025-02");
        assertThat(journal.usable()).isEqualTo(5);
        assertThat(journal.pending()).isOne();
        assertThat(journal.segments())
                .containsExactly(
                        new MusicJournal.Segment("0,108 167,43", "0,108 0,108 167,43 167,108"),
                        new MusicJournal.Segment("500,8", "500,108 500,8 500,108"),
                        new MusicJournal.Segment("833,80 1000,91", "833,108 833,80 1000,91 1000,108"));
    }
}
