package local.halo.neteasemusic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ListeningInsightsTest {
    private static final LocalDate TODAY = LocalDate.of(2025, 1, 2);
    private static final long START =
            TODAY.atStartOfDay().toInstant(ListeningHistory.ZONE).toEpochMilli();
    private final ListeningHistory h = new ListeningHistory();

    private ListeningInsights data() {
        return new ListeningStatistics(h, TODAY).insights();
    }

    @Test
    void leapDayYearBoundaryAndFutureClipping() {
        var feb = data().calendar("2024-02").current();
        assertThat(feb.days()).hasSize(29);
        assertThat(feb.days().getLast().date()).isEqualTo("2024-02-29");
        assertThat(data().calendar("2024").current().days()).hasSize(366);
        assertThat(data().calendar("2023").current().days()).hasSize(365);
        assertThat(data().calendar(null).current().days()).hasSize(2);
        assertThat(data().calendar("2025").current().days()).hasSize(2);
        var comparison = data().trends("2024-12-30", "2025-01-02", "previous");
        assertThat(comparison.current().days())
                .extracting(ListeningStatistics.Day::date)
                .containsExactly("2024-12-30", "2024-12-31", "2025-01-01", "2025-01-02");
        assertThat(comparison.comparison().from()).isEqualTo("2024-12-26");
        assertThat(comparison.comparison().through()).isEqualTo("2024-12-29");
        assertThat(data().trends("2024-12-30", "2025-01-02", "2024-02-28")
                        .comparison()
                        .through())
                .isEqualTo("2024-03-02");
        assertThat(data().trends(null, null, "none").comparison()).isNull();
    }

    @Test
    void rawZeroMissingLimitedAndUnsettledAreDifferent() {
        h.mergeReport(
                YearMonth.of(2024, 12),
                new ListeningHistory.Report(
                        "2024-12",
                        false,
                        List.of(
                                new ListeningHistory.Day("2024-12-30", 0L, 17L, 1L, false),
                                new ListeningHistory.Day("2024-12-31", 9L, null, null, true))),
                null,
                "secret",
                START);
        h.mergeReport(
                YearMonth.of(2025, 1),
                new ListeningHistory.Report(
                        "2025-01", true, List.of(new ListeningHistory.Day("2025-01-02", 40L, null, null, false))),
                null,
                "secret",
                START);
        var p = data().trends("2024-12-30", "2025-01-02", "none").current();
        assertThat(p.reportIssues()).hasSize(2);
        assertThat(p.days())
                .extracting(ListeningStatistics.Day::musicDurationRaw)
                .containsExactly(0L, 9L, null, 40L);
        assertThat(p.days()).extracting(ListeningStatistics.Day::recordedPlays).containsOnlyNulls();
        assertThat(p.days().get(1).limited()).isTrue();
        assertThat(p.days().get(3).provisional()).isTrue();
    }

    @Test
    void dayTracksRespectMidnightPaginationVersionAndRoleProjection() {
        h.collect(ListeningHistoryTest.batch(START - 1, START, START + 1), "private binding", START + 2, false);
        var details = data().details("2025-01-02", "1", "0");
        assertThat(details.rows()).extracting(ListeningInsights.Play::time).containsExactly(START + 1, START);
        assertThat(data().details("2025-01-01", "1", null).total()).isOne();
        h.collect(
                ListeningHistoryTest.batch(LongStream.range(START, START + 19).toArray()),
                "private binding",
                START + 25,
                false);
        var page = data().details("2025-01-02", "2", null);
        assertThat(page.rows()).hasSize(4);
        assertThat(page.total()).isEqualTo(19);
        assertThatThrownBy(() -> data().details("2025-01-02", "1", "9")).hasMessage("changed");
        var json = JsonMapper.builder().build();
        assertThat(json.writeValueAsString(page)).doesNotContain("private binding", "cookie", "\"id\"");
        assertThat(json.writeValueAsString(data().calendar("2025")))
                .doesNotContain("Private Song", "private binding", "time", "artists");
    }

    @Test
    void expiryRemovesOnlyDetailsAndPreservesChartAndYear() {
        long time = START - 40L * 86400000;
        h.collect(ListeningHistoryTest.batch(time, time + 1), "a", START, false);
        var date = ListeningHistory.date(time).toString();
        var before = data().calendar("2024");
        var trends = data().trends("2024-11-01", "2024-12-31", "none");
        assertThat(data().details(date, "1", null).total()).isEqualTo(2);
        h.configure(30, 0, true, TODAY);
        assertThat(data().details(date, "1", null).expired()).isTrue();
        assertThat(data().details(date, "1", null).rows()).isEmpty();
        assertThat(data().calendar("2024"))
                .usingRecursiveComparison()
                .ignoringFieldsMatchingRegexes(".*expired")
                .isEqualTo(before);
        assertThat(data().trends("2024-11-01", "2024-12-31", "none"))
                .usingRecursiveComparison()
                .ignoringFieldsMatchingRegexes(".*expired")
                .isEqualTo(trends);
        assertThat(h.annualSongs.get("2024").get("7").count()).isEqualTo(2);
    }

    @Test
    void rejectsInvalidUnboundedAndFutureDates() {
        for (var value : List.of("2025-02", "2024-13", "2009", "2024-1", "2024-02-10", "")) {
            assertThatThrownBy(() -> data().calendar(value)).hasMessage("settings");
        }
        assertThatThrownBy(() -> data().trends(null, "2024-01-01", null)).hasMessage("settings");
        assertThatThrownBy(() -> data().trends("2024-12-03", "2024-12-02", "none"))
                .hasMessage("settings");
        assertThatThrownBy(() -> data().trends("2024-12-01", "2025-01-02", "2025-01-01"))
                .hasMessage("settings");
        assertThatThrownBy(() -> data().trends("2022-12-31", "2024-12-31", "none"))
                .hasMessage("settings");
        assertThatThrownBy(() -> data().details("2023-02-29", "1", null)).hasMessage("settings");
        assertThatThrownBy(() -> data().details("2024-12-01", "-1", null)).hasMessage("settings");
    }
}
