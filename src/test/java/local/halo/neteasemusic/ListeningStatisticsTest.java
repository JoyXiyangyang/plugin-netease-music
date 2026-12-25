package local.halo.neteasemusic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import local.halo.neteasemusic.ListeningHistory.Artist;
import local.halo.neteasemusic.ListeningHistory.Track;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ListeningStatisticsTest {
    private static final LocalDate TODAY = LocalDate.of(2024, 3, 2);
    private static final long START =
            TODAY.atStartOfDay().toInstant(ListeningHistory.ZONE).toEpochMilli();
    private static final Artist A = new Artist("2", "Same");
    private static final Artist B = new Artist("10", "Same");
    private static final Artist UNKNOWN = new Artist(null, "no id");
    private final ListeningHistory h = new ListeningHistory();

    private void collect(List<Track> tracks) {
        var batch = new MusicArchive.Batch(
                "verified",
                "1",
                Map.of(),
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                new ListeningHistory.Window(tracks, 0),
                null,
                null);
        h.collect(batch, "binding", START + 60000, false);
    }

    private Track track(String id, long time, Artist... artists) {
        return new Track(id, time, "secret title", List.of(artists));
    }

    private ListeningStatistics stats() {
        return new ListeningStatistics(h, TODAY);
    }

    private ListeningStatistics.Ranking rank(String period) {
        return stats().artists(period, null, "1", MusicArchive.empty());
    }

    @Test
    void repeatCollaborationMidnightAndMissingId() {
        collect(List.of(
                track("7", START - 1, A, B),
                track("7", START, A, B, A),
                track("7", START + 1, A, B, A),
                track("7", START + 1, A, B, A),
                track("8", START + 2, B, UNKNOWN),
                track("9", START + 3, UNKNOWN)));
        var m = stats().daily(null);
        assertThat(m.days()).hasSize(2);
        assertThat(m.observedDays()).isEqualTo(2);
        var today = m.days().getFirst();
        assertThat(today.date()).isEqualTo("2024-03-02");
        assertThat(today.recordedPlays()).isEqualTo(4);
        assertThat(today.distinctSongs()).isEqualTo(3);
        assertThat(today.knownArtists()).isEqualTo(2);
        assertThat(today.incompleteCredits()).isEqualTo(2);
        assertThat(today.musicDurationRaw()).isNull();
        assertThat(m.days().getLast().recordedPlays()).isOne();
        var r = rank("7d");
        assertThat(r.observations().plays()).isEqualTo(5);
        assertThat(r.observations().incompleteCredits()).isEqualTo(2);
        assertThat(r.rows())
                .containsExactly(
                        new ListeningStatistics.RankedArtist(1, "10", "Same", 4, 2),
                        new ListeningStatistics.RankedArtist(2, "2", "Same", 3, 2));
        assertThat(JsonMapper.builder().build().writeValueAsString(r))
                .doesNotContain("secret title", "binding", "no id");
    }

    @Test
    void reportOnlyZeroProvisionalLimitedAndMissingRemainDistinct() {
        collect(List.of(track("7", START, UNKNOWN)));
        var report = new ListeningHistory.Report(
                "2024-03",
                true,
                List.of(
                        new ListeningHistory.Day("2024-03-01", 0L, 501L, 701L, false),
                        new ListeningHistory.Day("2024-03-02", 31L, 100L, 200L, true)));
        h.mergeReport(YearMonth.of(2024, 3), report, null, "a", START);
        var m = stats().daily(null);
        assertThat(m.reportDays()).isEqualTo(2);
        assertThat(m.observedDays()).isOne();
        assertThat(m.missingDays()).isZero();
        assertThat(m.days().getFirst().knownArtists()).isNull();
        assertThat(m.days().getFirst().limited()).isTrue();
        assertThat(m.days().getFirst().provisional()).isTrue();
        assertThat(m.days().getFirst().musicDurationRaw()).isEqualTo(31);
        var first = m.days().getLast();
        assertThat(first.musicDurationRaw()).isZero();
        assertThat(first.recordedPlays()).isNull();
        assertThat(first.distinctSongs()).isNull();
        assertThat(first.knownArtists()).isNull();
        var old = stats().daily("2024-02");
        assertThat(old.missingDays()).isEqualTo(29);
        assertThat(old.days().getFirst().musicDurationRaw()).isNull();
        assertThat(rank("history").rows()).isEmpty();
    }

    @Test
    void retentionDoesNotChangeRankingsOrStatistics() {
        long old = START - 40L * 86400000;
        collect(List.of(
                track("7", old, A, B), track("7", old + 1, A, B), track("8", old + 2, A), track("9", START, B)));
        var before = rank("90d");
        assertThat(rank("30d").observations().plays()).isEqualTo(1);
        var d = stats().day(ListeningHistory.date(old));
        h.configure(30, 0, true, TODAY);
        assertThat(h.entries).hasSize(1);
        var after = rank("90d");
        assertThat(after.observations().expiredDays()).isEqualTo(1);
        assertThat(after.rows()).isEqualTo(before.rows());
        assertThat(stats().day(ListeningHistory.date(old)))
                .usingRecursiveComparison()
                .ignoringFields("expired")
                .isEqualTo(d);
        var jan = stats().artists("month", "2024-01", "1", MusicArchive.empty());
        assertThat(jan.observations().plays()).isEqualTo(3);
        assertThat(jan.observations().through()).isEqualTo("2024-01-31");
        assertThat(stats().day(ListeningHistory.date(old)).expired()).isTrue();
    }

    @Test
    void oldChartsJoinOnSongIdAndNewChartsCarryStructuredCredits() {
        collect(List.of(track("1", START, A, B)));
        var rows = List.of(
                new MusicArchive.Track(1, "1", "title", "A / B", 5L, null),
                new MusicArchive.Track(2, "2", "title", "A / B", 11L, null),
                new MusicArchive.Track(3, "3", "title", "A", 3L, null, List.of(A, A, UNKNOWN)),
                new MusicArchive.Track(4, "4", "title", "A", null, null, List.of(A)),
                new MusicArchive.Track(5, "1", "title", "A / B", 5L, null));
        var archive = MusicArchive.empty()
                .merge(
                        new MusicArchive.Batch(
                                "verified", "7", Map.of(), null, rows, List.of(rows.getFirst()), List.of(), List.of()),
                        START,
                        "manual");
        var week = stats().artists("week", null, "1", archive);
        assertThat(week.observations()).isNull();
        assertThat(week.chart()).isEqualTo(new ListeningStatistics.Chart(START, 5, 2, 1, 1, 2, 1, 8L));
        assertThat(week.rows())
                .containsExactly(
                        new ListeningStatistics.RankedArtist(1, "2", "Same", 8, null),
                        new ListeningStatistics.RankedArtist(2, "10", "Same", 5, null));
        var all = stats().artists("all", null, "1", archive);
        assertThat(all.chart().countedPlays()).isEqualTo(5);
        assertThat(all.rows())
                .extracting(ListeningStatistics.RankedArtist::rank)
                .containsExactly(1, 1);
        assertThat(rank("week").chart().tracks()).isNull();
        assertThat(rank("history").observations().plays()).isOne();
        var visible = PublicMusic.project(archive, java.util.Set.of("week", "playCounts"));
        assertThat(JsonMapper.builder().build().writeValueAsString(visible)).doesNotContain("credits", "Same", "no id");
    }

    @Test
    void tiesStableAcrossPagesAndInvalidParametersRejected() {
        collect(IntStream.rangeClosed(1, 12)
                .mapToObj(i -> track("1" + i, START, new Artist(String.valueOf(i), "name")))
                .toList());
        var page = stats().artists("90d", null, "2", MusicArchive.empty());
        assertThat(page.rows()).extracting(ListeningStatistics.RankedArtist::id).containsExactly("11", "12");
        assertThat(page.rows())
                .extracting(ListeningStatistics.RankedArtist::rank)
                .containsExactly(1, 1);
        for (String month : List.of("2024-04", "2024-00", "2009-12", ""))
            assertThatThrownBy(() -> stats().daily(month)).hasMessage("settings");
        assertThatThrownBy(() -> rank("unknown")).hasMessage("settings");
        assertThatThrownBy(() -> stats().artists("all", "2024-01", "1", MusicArchive.empty()))
                .hasMessage("settings");
        assertThatThrownBy(() -> stats().artists("week", null, "-1", MusicArchive.empty()))
                .hasMessage("settings");
    }
}
