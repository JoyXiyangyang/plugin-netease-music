package local.halo.neteasemusic;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

// Calendar and comparison share the same daily projection. No track metadata or
// precise play times are included until the console requests one specific day.
final class ListeningInsights {
    private static final LocalDate FIRST = LocalDate.of(2010, 1, 1);
    private static final int MAX_DAYS = 731;
    private static final int PAGE_SIZE = 15;

    record Period(String from, String through, List<ListeningStatistics.Day> days, Map<String, String> reportIssues) {}

    record Series(String granularity, String today, long version, Period current, Period comparison, String recentIssue)
            implements AccountService.View {}

    record Play(long time, String title, List<String> artists) {}

    record Details(String date, long version, boolean expired, int page, int size, int total, List<Play> rows)
            implements AccountService.View {}

    private final ListeningStatistics stats;
    private final ListeningHistory history;
    private final LocalDate today;

    ListeningInsights(ListeningStatistics stats, ListeningHistory history, LocalDate today) {
        this.stats = stats;
        this.history = history;
        this.today = today;
    }

    private static AccountService.Failure invalid() {
        return new AccountService.Failure("settings");
    }

    private LocalDate parse(String input) {
        if (input == null || !input.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw invalid();
        try {
            var date = LocalDate.parse(input);
            if (date.isBefore(FIRST) || date.isAfter(today)) throw invalid();
            return date;
        } catch (DateTimeParseException e) {
            throw invalid();
        }
    }

    private Period range(LocalDate from, LocalDate through) {
        var rows = new ArrayList<ListeningStatistics.Day>();
        var issues = new TreeMap<String, String>();
        for (var day = from; !day.isAfter(through); day = day.plusDays(1)) {
            rows.add(stats.day(day));
            var month = YearMonth.from(day).toString();
            var attempt = history.reports.get(month);
            if (attempt != null && attempt.error() != null) issues.put(month, attempt.error());
        }
        return new Period(from.toString(), through.toString(), rows, issues);
    }

    Series calendar(String period) {
        if (period == null) period = YearMonth.from(today).toString();
        boolean year = period.length() == 4;
        var from = parse(period + (year ? "-01-01" : "-01"));
        var through =
                year ? from.plusYears(1).minusDays(1) : YearMonth.from(from).atEndOfMonth();
        var current = range(from, through.isAfter(today) ? today : through);
        return new Series(
                year ? "year" : "month", today.toString(), history.version, current, null, history.recentError);
    }

    Series trends(String start, String end, String compare) {
        if ((start == null) != (end == null)) throw invalid();
        var from = start == null ? today.minusDays(29) : parse(start);
        var through = end == null ? today : parse(end);
        long days = ChronoUnit.DAYS.between(from, through) + 1;
        if (days < 1 || days > MAX_DAYS) throw invalid();
        Period comparison = null;
        if (!"none".equals(compare)) {
            var reference = compare == null || "previous".equals(compare) ? from.minusDays(days) : parse(compare);
            var last = reference.plusDays(days - 1);
            if (reference.isBefore(FIRST) || last.isAfter(today)) throw invalid();
            comparison = range(reference, last);
        }
        return new Series(
                "range", today.toString(), history.version, range(from, through), comparison, history.recentError);
    }

    Details details(String date, String page, String version) {
        var target = parse(date);
        if (page == null || !page.matches("[1-9][0-9]{0,7}")) throw invalid();
        if (version != null && !Long.toString(history.version).equals(version))
            throw new AccountService.Failure("changed");
        boolean expired = history.expiredDays.containsKey(date);
        long start = target.atStartOfDay().toInstant(ListeningHistory.ZONE).toEpochMilli();
        long end = target.plusDays(1)
                .atStartOfDay()
                .toInstant(ListeningHistory.ZONE)
                .toEpochMilli();
        var tracks = expired
                ? List.<ListeningHistory.Track>of()
                : history.entries.values().stream()
                        .map(ListeningHistory.Entry::track)
                        .filter(t -> t.time() >= start && t.time() < end)
                        .sorted(Comparator.comparingLong(ListeningHistory.Track::time)
                                .reversed()
                                .thenComparing(ListeningHistory.Track::id))
                        .toList();
        int number = Math.min(Integer.parseInt(page), Math.max(1, (tracks.size() + PAGE_SIZE - 1) / PAGE_SIZE));
        var rows = tracks.stream()
                .skip((long) (number - 1) * PAGE_SIZE)
                .limit(PAGE_SIZE)
                .map(t -> new Play(
                        t.time(),
                        t.title(),
                        t.artists().stream()
                                .map(a -> a.name() == null ? "未知歌手" : a.name())
                                .toList()))
                .toList();
        return new Details(date, history.version, expired, number, PAGE_SIZE, tracks.size(), rows);
    }
}
