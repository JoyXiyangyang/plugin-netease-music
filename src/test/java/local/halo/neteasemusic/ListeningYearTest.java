package local.halo.neteasemusic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ListeningYearTest {
    private static final LocalDate TODAY = LocalDate.of(2024, 3, 1);
    private static final long NOW =
            TODAY.atStartOfDay().toInstant(ListeningHistory.ZONE).toEpochMilli();
    private static final long DAY = 86400000L;
    private final ListeningHistory h = new ListeningHistory();

    private ListeningYear.Report year(String year) {
        return new ListeningStatistics(h, TODAY).annual(year);
    }

    @Test
    void extendedYearRequiresExplicitPageGrantsAndNeverChangesPublicAnnual() {
        h.collect(ListeningHistoryTest.batch(NOW - DAY, NOW - 1, NOW), "private", NOW, false);
        var stats = new ListeningStatistics(h, TODAY);
        var original = new PublicListening(stats, h, TODAY, Set.of("annual"));
        var page = original.yearPage("2024");
        assertThat(page.months()).isNull();
        assertThat(page.hours()).isNull();
        assertThat(page.songs()).isNull();
        assertThat(page.artists()).isNull();
        assertThat(page.songSample()).isFalse();
        var none = Set.<String>of();
        for (var key : List.of("annualMonths", "annualHours", "annualSongs", "annualArtists")) {
            var grant = Set.of("annual", key);
            assertThat(new Visibility(grant, none, none).page()).contains(key);
            assertThatThrownBy(() -> new Visibility(Set.of(key), none, none)).hasMessage("settings");
            assertThatThrownBy(() -> new Visibility(none, grant, none)).hasMessage("settings");
            assertThatThrownBy(() -> new Visibility(none, none, grant)).hasMessage("settings");
            var visible = new PublicListening(stats, h, TODAY, grant);
            var details = visible.yearPage("2024");
            assertThat(details.months() != null).isEqualTo(key.equals("annualMonths"));
            assertThat(details.hours() != null).isEqualTo(key.equals("annualHours"));
            assertThat(details.songs() != null).isEqualTo(key.equals("annualSongs"));
            assertThat(details.artists() != null).isEqualTo(key.equals("annualArtists"));
            assertThat(visible.annual("2024")).isEqualTo(page.summary());
            assertThat(new PublicListening(stats, h, TODAY, Set.of(key)).yearPage(null))
                    .isNull();
        }
    }

    @Test
    void emptyYearAndFootprintsNeverInventDailyOrTrackValues() {
        var empty = year(null);
        assertThat(empty.coverage().days()).isEqualTo(61);
        assertThat(empty.coverage().active()).isNull();
        assertThat(empty.musicRaw()).isNull();
        assertThat(empty.plays()).isNull();
        assertThat(empty.hours()).isEmpty();
        assertThat(empty.knownArtists()).isNull();
        assertThat(empty.distinctSongs()).isNull();
        var foot = new ListeningHistory.Footprint("2020", 0L, 9L);
        h.replaceFootprints(List.of(foot), NOW);
        var result = year("2020");
        assertThat(result.footprint()).isEqualTo(foot);
        assertThat(result.coverage().missing()).isEqualTo(366);
        assertThat(result.availableYears()).containsExactly("2020");
        assertThat(result.musicRaw()).isNull();
        assertThat(result.songs()).isEmpty();
        assertThatThrownBy(() -> h.replaceFootprints(List.of(foot, foot), NOW)).hasMessage("unavailable");
        assertThatThrownBy(() -> h.replaceFootprints(List.of(new ListeningHistory.Footprint("2023", 2L, 3L)), NOW))
                .hasMessage("partial");
        assertThat(year("2020").footprint()).isEqualTo(foot);
        for (var invalid : List.of("2009", "2025", "", "2022-12", " 2024", "null")) {
            assertThatThrownBy(() -> year(invalid)).hasMessage("settings");
        }
    }

    @Test
    void activeDaysAreUnionAndDailyMusicExcludesCappedAndAnnualValues() {
        h.collect(ListeningHistoryTest.batch(NOW - DAY, NOW - 1, NOW), "private", NOW, false);
        h.mergeReport(
                YearMonth.of(2024, 2),
                new ListeningHistory.Report(
                        "2024-02",
                        false,
                        List.of(
                                new ListeningHistory.Day("2024-02-26", 33L, null, null, true),
                                new ListeningHistory.Day("2024-02-27", 0L, 12L, null, false),
                                new ListeningHistory.Day("2024-02-28", 8L, null, null, false),
                                new ListeningHistory.Day("2024-02-29", 9L, null, null, false))),
                null,
                "private",
                NOW);
        h.mergeReport(
                YearMonth.of(2024, 3),
                new ListeningHistory.Report(
                        "2024-03", true, List.of(new ListeningHistory.Day("2024-03-01", 0L, null, null, false))),
                null,
                "private",
                NOW);
        h.replaceFootprints(List.of(new ListeningHistory.Footprint("2024", 700L, 1600L)), NOW);
        var result = year("2024");
        assertThat(result.musicRaw()).isEqualTo("17");
        assertThat(result.months().get(2).musicRaw()).isEqualTo("0");
        assertThat(result.months().get(1).reported()).containsExactly(27, 28, 29);
        assertThat(result.months().get(1).limited()).containsExactly(26);
        assertThat(result.coverage()).isEqualTo(new ListeningYear.Coverage(61, 4, 2, 1, 1, 2, 0, 2, 56, 3));
        assertThat(result.hours().get(0)).isEqualTo(2L);
        assertThat(result.hours().get(23)).isOne();
        var view = new PublicListening(
                        new ListeningStatistics(h, TODAY),
                        h,
                        TODAY,
                        Set.of("annual", "annualMonths", "annualHours", "annualSongs", "annualArtists"))
                .yearPage(null);
        assertThat(view.months()).extracting(MusicYearPage.Month::music).containsExactly(null, "17", "0");
        assertThat(view.months().getFirst().active()).isNull();
        assertThat(view.months().get(1).musicHeight()).isEqualTo(100);
        assertThat(view.hours()).hasSize(24);
        assertThat(view.hours().getFirst().peak()).isTrue();
        assertThat(view.hours().get(23).height()).isEqualTo(50);
        assertThat(view.songs().getFirst().plays()).isEqualTo(3);
        assertThat(view.artists().getFirst().plays()).isEqualTo(3);
        assertThat(JsonMapper.builder().build().writeValueAsString(view))
                .doesNotContain("private", "footprintsAt", "availableYears", "reportIssue", "12345678");
        assertThat(result.incompleteCredits()).isEqualTo(3L);
        assertThat(result.plays()).isEqualTo(3L);
        assertThat(result.artists().getFirst().plays()).isEqualTo(3L);
        assertThat(result.songs().getFirst().plays()).isEqualTo(3L);
        assertThat(JsonMapper.builder().build().writeValueAsString(result))
                .doesNotContain("private", "binding", "\"time\"", "cookie", "12345678");
    }

    @Test
    void expiredAndLiveCopiesOfOneSongMergeOnceAcrossMidnightAndYears() {
        var batch = ListeningHistoryTest.batch(NOW - 60 * DAY - 1, NOW - 60 * DAY, NOW - 1, NOW);
        h.collect(batch, "first", NOW, false);
        h.collect(batch, "other", NOW, false);
        var before = year("2024");
        assertThat(before.plays()).isEqualTo(3L);
        assertThat(year("2023").plays()).isOne();
        assertThat(before.availableYears()).containsExactly("2024", "2023");
        h.configure(30, 0, true, TODAY);
        var after = year("2024");
        assertThat(after.coverage().expired()).isOne();
        assertThat(after)
                .usingRecursiveComparison()
                .ignoringFields("coverage.expired")
                .isEqualTo(before);
        assertThat(after.distinctSongs()).isOne();
        assertThat(after.songs().getFirst().plays()).isEqualTo(3L);
        assertThat(year("2023").songs().getFirst().plays()).isOne();
        assertThat(year("2023").hours().get(23)).isOne();
    }

    @Test
    void topTenAreStableWithTiesCollaborationsAndSameNames() {
        var artists = List.of(
                new ListeningHistory.Artist("2", "X"),
                new ListeningHistory.Artist("2", "X"),
                new ListeningHistory.Artist("3", "X"));
        var tracks = IntStream.rangeClosed(1, 12)
                .mapToObj(n -> new ListeningHistory.Track(String.valueOf(n), NOW, "song" + n, artists))
                .toList();
        h.collect(
                new MusicArchive.Batch(
                        "verified",
                        "9",
                        Map.of(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        new ListeningHistory.Window(tracks, 0),
                        null,
                        null),
                "private",
                NOW,
                false);
        var report = year(null);
        assertThat(report.distinctSongs()).isEqualTo(12);
        assertThat(report.songs()).hasSize(10);
        assertThat(report.songs().getLast().title()).isEqualTo("song10");
        assertThat(report.songs()).extracting(ListeningYear.TopSong::rank).containsOnly(1);
        assertThat(report.knownArtists()).isEqualTo(2);
        assertThat(report.artists())
                .extracting(ListeningStatistics.RankedArtist::plays)
                .containsOnly(12L);
    }
}
