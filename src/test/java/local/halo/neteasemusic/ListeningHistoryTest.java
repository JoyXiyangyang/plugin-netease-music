package local.halo.neteasemusic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ListeningHistoryTest {
    private static final LocalDate TODAY = LocalDate.of(2024, 3, 1);
    private static final long MIDNIGHT =
            TODAY.atStartOfDay().toInstant(ListeningHistory.ZONE).toEpochMilli();
    private static final long NOW = MIDNIGHT + 60000;
    private static final YearMonth FEB = YearMonth.of(2024, 2);

    static MusicArchive.Batch batch(long... times) {
        var rows = java.util.Arrays.stream(times)
                .mapToObj(t -> new ListeningHistory.Track(
                        "7",
                        t,
                        "Private Song",
                        List.of(new ListeningHistory.Artist("31", "A"), new ListeningHistory.Artist(null, "B"))))
                .toList();
        return new MusicArchive.Batch(
                "verified",
                "12345678",
                Map.of(),
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                new ListeningHistory.Window(rows, 0),
                null,
                null);
    }

    @Test
    void observesReplaysAcrossMidnightDeduplicatesOverlapsAndKeepsSummariesOnExpiry() {
        var h = new ListeningHistory();
        var b = batch(MIDNIGHT - 1, MIDNIGHT, MIDNIGHT + 1, MIDNIGHT + 1);
        h.collect(b, "first", NOW, false);
        assertThat(h.retention).isEqualTo(90);
        assertThat(h.added).isEqualTo(3);
        h.collect(b, "new binding", NOW, false);
        assertThat(h.added).isZero();
        assertThat(h.page(1, TODAY).rows())
                .extracting(ListeningHistory.Track::time)
                .containsExactly(MIDNIGHT + 1, MIDNIGHT, MIDNIGHT - 1);
        var day = h.summaries.get("2024-03-01");
        assertThat(day.songs().get("7").count()).isEqualTo(2);
        assertThat(day.hours()[0]).isEqualTo(2);
        assertThat(day.songs().get("7").artists()).hasSize(2);
        assertThat(h.summaries.get("2024-02-29").hours()[23]).isEqualTo(1);
        assertThat(h.prune(TODAY.plusDays(89))).isTrue();
        assertThat(h.entries).hasSize(2);
        assertThat(h.prune(TODAY.plusDays(90))).isTrue();
        assertThat(h.entries).isEmpty();
        assertThat(h.summaries).isEmpty();
        var totals = h.expiredDays.get("2024-03-01");
        assertThat(totals.uniqueSongs()).isOne();
        assertThat(totals.hours()[0]).isEqualTo(2);
        assertThat(totals.artists().get("31").count()).isEqualTo(2);
        assertThat(totals.uncredited()).isEqualTo(2);
        assertThat(h.annualSongs.get("2024").get("7").count()).isEqualTo(3);
        h.configure(0, 0, false, TODAY.plusDays(90));
        h.collect(b, "again", NOW + 90L * 86400000, false);
        assertThat(h.entries).isEmpty();
        assertThat(h.summaries).isEmpty();
        assertThat(h.annualSongs.get("2024").get("7").count()).isEqualTo(3);
    }

    @Test
    void outageSurvivesRecoveryWithoutInferringAListeningGap() {
        var h = new ListeningHistory();
        h.collect(batch(MIDNIGHT), "a", NOW, false);
        h.collect(MusicArchive.Batch.failure("unavailable"), "a", NOW + 1, false);
        h.collect(MusicArchive.Batch.failure("timeout"), "a", NOW + 2, false);
        h.collect(batch(MIDNIGHT), "a", NOW + 3, false);
        assertThat(h.entries).hasSize(1);
        assertThat(h.page(1, TODAY).outages())
                .containsExactly(new ListeningHistory.Outage(NOW + 1, NOW + 3, "unavailable"));
    }

    @Test
    void fivePoliciesAndShorteningGuard() {
        for (int days : new int[] {30, 90, 180, 365, 0}) {
            var h = new ListeningHistory();
            h.configure(days, 0, true, TODAY);
            int age = days == 0 ? 3000 : days;
            h.collect(batch(MIDNIGHT - age * 86400000L, MIDNIGHT - (age - 1) * 86400000L), "a", NOW, false);
            assertThat(h.entries).hasSize(days == 0 ? 2 : 1);
            assertThat(h.outside).isEqualTo(days == 0 ? 0 : 1);
            assertThat(h.prune(TODAY.plusYears(10))).isEqualTo(days != 0);
        }
        var h = new ListeningHistory();
        h.collect(batch(MIDNIGHT - 31L * 86400000), "a", NOW, false);
        assertThatThrownBy(() -> h.configure(30, 0, false, TODAY)).hasMessage("settings");
        assertThatThrownBy(() -> h.configure(31, 0, true, TODAY)).hasMessage("settings");
        assertThatThrownBy(() -> h.configure(30, 1, true, TODAY)).hasMessage("changed");
        assertThat(h.entries).hasSize(1);
        h.configure(30, 0, true, TODAY);
        assertThat(h.entries).isEmpty();
        assertThat(h.expiredDays).hasSize(1);
    }

    @Test
    void reportGapsRemainDistinctFromZeroAndSettledDaysReplaceEstimates() {
        var h = new ListeningHistory();
        var rows = IntStream.rangeClosed(1, 29)
                .mapToObj(i -> new ListeningHistory.Day(FEB.atDay(i).toString(), (long) i - 1, 2L, null, false))
                .toList();
        var partial = new ListeningHistory.Report("2024-02", true, List.of(rows.getFirst(), rows.getLast()));
        h.mergeReport(FEB, partial, null, "a", MIDNIGHT - 1);
        var c = h.page(1, TODAY).coverage();
        assertThat(c.days()).isEqualTo(2);
        assertThat(c.provisional()).isEqualTo(2);
        assertThat(c.gaps()).containsExactly(new ListeningHistory.Span("2024-02-02", "2024-02-28"));
        assertThat(c.issues()).containsEntry("2024-02", "partial");
        var report = new ListeningHistory.Report("2024-02", false, rows);
        h.mergeReport(FEB, report, null, "a", NOW);
        h.mergeReport(FEB, report, null, "a", NOW);
        var full = h.page(1, TODAY).coverage();
        assertThat(full.days()).isEqualTo(29);
        assertThat(full.provisional()).isZero();
        assertThat(full.gaps()).isEmpty();
        assertThat(full.issues()).isEmpty();
        assertThat(h.dates.get("2024-02-01").day().music()).isZero();
        assertThat(h.dates.get("2024-02-29").day().music()).isEqualTo(28);
        assertThat(h.entries).isEmpty();
        h.mergeReport(
                FEB,
                new ListeningHistory.Report("2024-02", false, List.of(rows.getFirst(), rows.getFirst())),
                null,
                "a",
                NOW);
        assertThat(h.page(1, TODAY).coverage().issues()).containsEntry("2024-02", "malformed");
        assertThat(h.dates).hasSize(29);
        h.mergeReport(FEB.minusMonths(1), null, "missing", "a", NOW);
        assertThat(h.page(1, TODAY).coverage().gaps())
                .containsExactly(new ListeningHistory.Span("2024-01-01", "2024-01-31"));
        assertThatThrownBy(() -> ListeningHistory.month("2024-04", NOW)).hasMessage("settings");
        assertThatThrownBy(() -> ListeningHistory.month("2024-99", NOW)).hasMessage("settings");
    }
}
