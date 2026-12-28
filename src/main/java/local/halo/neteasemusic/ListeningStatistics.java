package local.halo.neteasemusic;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import local.halo.neteasemusic.ListeningHistory.Artist;
import local.halo.neteasemusic.ListeningHistory.DailyTotals;
import local.halo.neteasemusic.ListeningHistory.Song;

// A read-only projection of one account. A dated observation, a report value and a
// rolling chart count answer different questions. Never add them to one another.
final class ListeningStatistics {
    private static final int PAGE_SIZE = 10;
    private final ListeningHistory history;
    private final LocalDate today;
    private final ListeningIndex index;

    ListeningStatistics(ListeningHistory history, LocalDate today) {
        this(history, today, ListeningIndex.prepare(history, today));
    }

    ListeningStatistics(ListeningHistory history, LocalDate today, ListeningIndex index) {
        this.history = history;
        this.today = today;
        this.index = index;
    }

    List<ListeningHistory.Track> tracks(LocalDate date) {
        return index.tracks(date);
    }

    ListeningHistory.Page page(int number) {
        return history.page(number, today, index);
    }

    PublicListening publication(Set<String> fields) {
        return new PublicListening(this, history, today, fields);
    }

    ListeningInsights insights() {
        return new ListeningInsights(this, history, today);
    }

    record Day(
            String date,
            Integer recordedPlays,
            Integer distinctSongs,
            Integer knownArtists,
            Integer incompleteCredits,
            boolean expired,
            Long musicDurationRaw,
            String reportSource,
            boolean limited,
            boolean provisional) {}

    record Month(
            String month,
            String today,
            List<Day> days,
            int observedDays,
            int reportDays,
            int missingDays,
            String reportIssue,
            String recentIssue)
            implements AccountService.View {}

    record RankedArtist(int rank, String id, String name, long plays, Integer observedDays) {}

    record Observations(String from, String through, int days, int expiredDays, Long plays, long incompleteCredits) {}

    record Chart(
            long updatedAt,
            Integer tracks,
            int matched,
            int viaHistory,
            int missingCounts,
            int incompleteCredits,
            int duplicates,
            Long countedPlays) {}

    record Ranking(
            String period,
            String today,
            String source,
            Observations observations,
            Chart chart,
            String issue,
            int page,
            int size,
            int total,
            long maximum,
            List<RankedArtist> rows)
            implements AccountService.View {}

    // Calendar, hourly distribution and artist rankings share one read-only projection.
    private final Map<String, DailyTotals> dailyTotals = new HashMap<>();

    DailyTotals totals(String date) {
        return dailyTotals.computeIfAbsent(date, this::readTotals);
    }

    private DailyTotals readTotals(String date) {
        var saved = history.expiredDays.get(date);
        if (saved != null) return saved;
        var summary = history.summaries.get(date);
        return summary == null ? null : ListeningHistory.totals(summary);
    }

    private static int plays(DailyTotals day) {
        return Arrays.stream(day.hours()).sum();
    }

    Day day(LocalDate date) {
        String key = date.toString();
        var observed = totals(key);
        var metric = history.dates.get(key);
        return new Day(
                key,
                observed == null ? null : plays(observed),
                observed == null ? null : observed.uniqueSongs(),
                observed == null || observed.artists().isEmpty()
                        ? null
                        : observed.artists().size(),
                observed == null ? null : observed.uncredited(),
                history.expiredDays.containsKey(key),
                metric == null ? null : metric.day().music(),
                metric == null ? null : metric.source(),
                metric != null && metric.day().limited(),
                metric != null && "listen_data_realtime_report".equals(metric.source()));
    }

    private YearMonth selected(String month) {
        return month == null
                ? YearMonth.from(today)
                : ListeningHistory.month(
                        month,
                        today.atStartOfDay().toInstant(ListeningHistory.ZONE).toEpochMilli());
    }

    Month daily(String month) {
        var target = selected(month);
        var days = new ArrayList<Day>();
        int observations = 0, reports = 0, missing = 0;
        for (var date = target.atDay(1);
                !date.isAfter(today) && !date.isAfter(target.atEndOfMonth());
                date = date.plusDays(1)) {
            var row = day(date);
            days.add(row);
            if (row.recordedPlays != null) observations++;
            if (row.musicDurationRaw != null) reports++;
            if (row.recordedPlays == null && row.musicDurationRaw == null) missing++;
        }
        var attempt = history.reports.get(target.toString());
        return new Month(
                target.toString(),
                today.toString(),
                days.reversed(),
                observations,
                reports,
                missing,
                attempt == null ? null : attempt.error(),
                history.recentError);
    }

    Ranking artists(String period, String month, String page, MusicArchive archive) {
        if (page == null
                || !page.matches("[1-9][0-9]{0,7}")
                || period == null
                || month != null && !"month".equals(period)) throw new AccountService.Failure("settings");
        int number = Integer.parseInt(page);
        return switch (period) {
            case "week", "all" -> chart(period, number, "week".equals(period) ? archive.week() : archive.all());
            case "7d", "30d", "90d", "month", "history" -> observations(period, month, number);
            default -> throw new AccountService.Failure("settings");
        };
    }

    private static final class Score {
        final String id;
        String name;
        long plays;
        int days;

        Score(String id) {
            this.id = id;
        }

        void add(String display, long amount) {
            if (display != null && !display.isBlank()) name = display;
            plays = Math.addExact(plays, amount);
            days++;
        }
    }

    private Ranking observations(String period, String month, int page) {
        var labels = observedDates();
        var target = selected(month);
        var from =
                switch (period) {
                    case "7d" -> today.minusDays(6);
                    case "30d" -> today.minusDays(29);
                    case "90d" -> today.minusDays(89);
                    case "month" -> target.atDay(1);
                    default -> labels.isEmpty() ? today : LocalDate.parse(labels.first());
                };
        var through = "month".equals(period) && target.atEndOfMonth().isBefore(today) ? target.atEndOfMonth() : today;
        return observations(period, page, labels, from, through);
    }

    private TreeSet<String> observedDates() {
        var labels = new TreeSet<>(history.summaries.keySet());
        labels.addAll(history.expiredDays.keySet());
        labels.tailSet(today.toString(), false).clear();
        return labels;
    }

    ListeningYear.Report annual(String year) {
        return ListeningYear.build(this, history, year == null ? String.valueOf(today.getYear()) : year);
    }

    Ranking yearlyArtists(LocalDate from, LocalDate through) {
        return observations("year", 1, observedDates(), from, through);
    }

    private Ranking observations(String period, int page, TreeSet<String> labels, LocalDate from, LocalDate through) {
        var scores = new HashMap<String, Score>();
        int days = 0, expired = 0;
        long recordings = 0, incomplete = 0;
        for (var label : labels.subSet(from.toString(), true, through.toString(), true)) {
            var day = totals(label);
            days++;
            if (history.expiredDays.containsKey(label)) expired++;
            recordings += plays(day);
            incomplete += day.uncredited();
            day.artists()
                    .forEach((id, value) ->
                            scores.computeIfAbsent(id, Score::new).add(value.name(), value.count()));
        }
        var scope = new Observations(
                from.toString(), through.toString(), days, expired, days == 0 ? null : recordings, incomplete);
        return rank(period, page, scores, scope, null, history.recentError);
    }

    // M6 charts only have a presentation string. Join by track ID, never split names
    // on a slash or infer an identity from identical display names.
    private Map<String, List<Artist>> catalog(Set<String> needed) {
        var found = new HashMap<String, List<Artist>>();
        if (needed.isEmpty()) return found;
        for (var year : new TreeSet<>(history.annualSongs.keySet())) {
            addCredits(found, needed, history.annualSongs.get(year));
        }
        for (var date : new TreeSet<>(history.summaries.keySet())) {
            if (date.compareTo(today.toString()) > 0) break;
            addCredits(found, needed, history.summaries.get(date).songs());
        }
        return found;
    }

    private static void addCredits(Map<String, List<Artist>> found, Set<String> needed, Map<String, Song> songs) {
        songs.forEach((id, song) -> {
            if (needed.contains(id) && song.artists().stream().anyMatch(a -> a.id() != null))
                found.put(id, song.artists());
        });
    }

    private Ranking chart(String period, int page, MusicArchive.Section<List<MusicArchive.Track>> section) {
        var scores = new HashMap<String, Score>();
        var tracks = section.data() == null ? List.<MusicArchive.Track>of() : section.data();
        var needed = new HashSet<String>();
        for (var track : tracks) if (track.credits() == null) needed.add(track.id());
        var fallback = catalog(needed);
        int matched = 0, missing = 0, incomplete = 0, duplicates = 0, legacy = 0;
        long counted = 0;
        var seen = new HashSet<String>();
        for (var track : tracks) {
            if (!seen.add(track.id())) {
                duplicates++;
                continue;
            }
            if (track.playCount() == null) {
                missing++;
                continue;
            }
            if (track.playCount() == 0) continue;
            var artists = track.credits() != null ? track.credits() : fallback.getOrDefault(track.id(), List.of());
            var ids = new HashSet<String>();
            boolean partial = artists.isEmpty();
            for (var artist : artists) {
                if (artist.id() == null) {
                    partial = true;
                    continue;
                }
                if (ids.add(artist.id()))
                    scores.computeIfAbsent(artist.id(), Score::new).add(artist.name(), track.playCount());
            }
            if (partial) incomplete++;
            if (ids.isEmpty()) continue;
            if (track.credits() == null) legacy++;
            matched++;
            counted = Math.addExact(counted, track.playCount());
        }
        var scope = new Chart(
                section.updatedAt(),
                section.data() == null ? null : tracks.size(),
                matched,
                legacy,
                missing,
                incomplete,
                duplicates,
                matched == 0 ? null : counted);
        return rank(period, page, scores, null, scope, section.error());
    }

    private Ranking rank(
            String period, int page, Map<String, Score> scores, Observations local, Chart chart, String issue) {
        var ordered = scores.values().stream()
                .sorted(Comparator.comparingLong((Score s) -> s.plays)
                        .reversed()
                        .thenComparingInt(s -> s.id.length())
                        .thenComparing(s -> s.id))
                .toList();
        int number = Math.min(page, Math.max(1, (ordered.size() + PAGE_SIZE - 1) / PAGE_SIZE));
        int offset = (number - 1) * PAGE_SIZE;
        var rows = new ArrayList<RankedArtist>();
        int rank = 0;
        for (int i = 0; i < Math.min(ordered.size(), offset + PAGE_SIZE); i++) {
            var s = ordered.get(i);
            if (i == 0 || s.plays != ordered.get(i - 1).plays) rank = i + 1;
            if (i >= offset) rows.add(new RankedArtist(rank, s.id, s.name, s.plays, local == null ? null : s.days));
        }
        return new Ranking(
                period,
                today.toString(),
                local == null ? "user_record" : "record_recent_song",
                local,
                chart,
                issue,
                number,
                PAGE_SIZE,
                ordered.size(),
                ordered.isEmpty() ? 0 : ordered.getFirst().plays,
                rows);
    }
}
