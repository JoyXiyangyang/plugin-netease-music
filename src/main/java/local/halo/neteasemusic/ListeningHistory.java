package local.halo.neteasemusic;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

// One private, authenticated document per account. Only projections are sent to the console.
// Recent plays are observations. Monthly report values are a separate series, never increments.
final class ListeningHistory {
    static final ZoneOffset ZONE = ZoneOffset.ofHours(8);
    static final int SIZE = 15;
    static final Set<Integer> RETENTION = Set.of(30, 90, 180, 365, 0);

    record Artist(String id, String name) {}

    record Track(String id, long time, String title, List<Artist> artists) {}

    record Window(List<Track> plays, int skipped) {}

    record Day(String date, Long music, Long podcast, Long audiobook, Boolean limited) {}

    record Report(String month, boolean live, List<Day> days) {}

    record Entry(Track track, String binding) {}

    record Song(String title, List<Artist> artists, int count) {}

    record Summary(Map<String, Song> songs, int[] hours, boolean expired) {}

    record ArtistCount(String name, int count) {}

    record DailyTotals(int uniqueSongs, int[] hours, Map<String, ArtistCount> artists, int uncredited) {}

    record Outage(long failedAt, long recoveredAt, String reason) {}

    record Metric(Day day, String source, long fetchedAt, String binding) {}

    record Attempt(String end, String error, long checkedAt) {}

    record Span(String from, String through) {}

    record Coverage(
            String from,
            String through,
            int days,
            int provisional,
            int limited,
            List<Span> gaps,
            Map<String, String> issues) {}

    record Page(
            int retention,
            long version,
            String today,
            int page,
            int size,
            int total,
            List<Track> rows,
            long lastAttempt,
            long lastSuccess,
            String recentError,
            int received,
            int skipped,
            int added,
            int outside,
            int expiredDays,
            int recordedDays,
            List<Outage> outages,
            Coverage coverage)
            implements AccountService.View {}

    // Separate from daily music totals. The provider's yearly counters have a different scope.
    record Footprint(String year, Long playNum, Long playDuration) {}

    public Map<String, Footprint> footprints = new TreeMap<>();
    public long footprintsAt;

    void replaceFootprints(List<Footprint> items, long now) {
        var next = new TreeMap<String, Footprint>();
        var current = Integer.toString(date(now).getYear());
        if (items == null || items.isEmpty() || items.size() > 100) throw new AccountService.Failure("unavailable");
        for (var item : items) {
            if (item == null
                    || item.year == null
                    || !item.year.matches("20[1-9][0-9]")
                    || item.year.compareTo(current) > 0
                    || !nonnegative(item.playNum)
                    || !nonnegative(item.playDuration)
                    || (item.playNum == null && item.playDuration == null)
                    || next.put(item.year, item) != null) throw new AccountService.Failure("unavailable");
        }
        // A truncated response must not erase older years.
        if (!next.keySet().containsAll(footprints.keySet())) throw new AccountService.Failure("partial");
        footprints = next;
        footprintsAt = now;
    }

    public int retention = 90;
    public long version;
    public Map<String, Entry> entries = new HashMap<>();
    public Map<String, Summary> summaries = new TreeMap<>();
    public Map<String, DailyTotals> expiredDays = new TreeMap<>();
    public Map<String, Map<String, Song>> annualSongs = new TreeMap<>();
    public List<Outage> outages = new ArrayList<>();
    public Map<String, Metric> dates = new TreeMap<>();
    public TreeMap<String, Attempt> reports = new TreeMap<>();
    public long lastAttempt;
    public long lastSuccess;
    public String recentError;
    public int received, skipped, added, outside;

    static LocalDate date(long time) {
        return Instant.ofEpochMilli(time).atOffset(ZONE).toLocalDate();
    }

    static YearMonth month(String value, long now) {
        try {
            var target = YearMonth.parse(value);
            if (value.length() == 7 && target.getYear() >= 2010 && !target.isAfter(YearMonth.from(date(now))))
                return target;
        } catch (RuntimeException ignored) {
        }
        throw new AccountService.Failure("settings");
    }

    private LocalDate cutoff(LocalDate today) {
        return retention == 0 ? LocalDate.MIN : today.minusDays(retention - 1L);
    }

    // A day and all its counters are committed together before any detail is dropped.
    boolean prune(LocalDate today) {
        if (retention == 0) return false;
        var first = cutoff(today);
        var expired = new java.util.TreeSet<String>();
        for (var entry : entries.values()) {
            var day = date(entry.track.time);
            if (!day.isBefore(first)) continue;
            String label = day.toString();
            var summary = summaries.get(label);
            if (summary == null || !summary.songs.containsKey(entry.track.id))
                throw new AccountService.Failure("storage");
            expired.add(label);
        }
        if (expired.isEmpty()) return false;
        for (String label : expired) {
            var summary = summaries.remove(label);
            expiredDays.put(label, totals(summary));
            // Keep a yearly ranking without retaining a list of songs tied to this date.
            var year = annualSongs.computeIfAbsent(label.substring(0, 4), k -> new HashMap<>());
            summary.songs.forEach((id, song) ->
                    year.merge(id, song, (old, next) -> new Song(next.title, next.artists, old.count + next.count)));
        }
        entries.values().removeIf(e -> date(e.track.time).isBefore(first));
        return true;
    }

    static DailyTotals totals(Summary summary) {
        Map<String, ArtistCount> artists = new HashMap<>();
        int uncredited = 0;
        for (var song : summary.songs.values()) {
            var seen = new HashSet<String>();
            boolean missing = song.artists.isEmpty();
            for (var artist : song.artists) {
                if (artist.id == null) missing = true;
                else if (seen.add(artist.id)) {
                    artists.compute(
                            artist.id,
                            (id, old) -> new ArtistCount(artist.name, song.count + (old == null ? 0 : old.count)));
                }
            }
            if (missing) uncredited += song.count;
        }
        return new DailyTotals(summary.songs.size(), summary.hours, artists, uncredited);
    }

    void configure(int days, long expected, boolean confirmed, LocalDate today) {
        if (expected != version) throw new AccountService.Failure("changed");
        if (!RETENTION.contains(days) || (!confirmed && days > 0 && (retention == 0 || days < retention))) {
            throw new AccountService.Failure("settings");
        }
        prune(today);
        retention = days;
        prune(today);
    }

    private static boolean id(String value) {
        return value != null && value.matches("[1-9][0-9]{0,19}");
    }

    private static boolean valid(Track t, long now) {
        return t != null
                && id(t.id)
                && t.time >= 1262304000000L
                && t.time <= now + 60000
                && t.title != null
                && !t.title.isBlank()
                && t.title.length() <= 256
                && t.artists != null
                && t.artists.size() <= 50
                && t.artists.stream()
                        .allMatch(a ->
                                a != null && (a.id == null || id(a.id)) && (a.name == null || a.name.length() <= 256));
    }

    void collect(MusicArchive.Batch batch, String binding, long now, boolean settle) {
        var today = date(now);
        prune(today);
        lastAttempt = now;
        received = skipped = added = outside = 0;
        recentError = batch.error("recent");
        var window = batch.recent();
        if (recentError == null
                && (window == null
                        || window.plays == null
                        || window.plays.size() > 1000
                        || window.skipped < 0
                        || window.skipped > 1000
                        || !window.plays.stream().allMatch(t -> valid(t, now)))) {
            recentError = "malformed";
        }
        boolean outage = !outages.isEmpty() && outages.getLast().recoveredAt == 0;
        if (recentError != null && !outage) outages.add(new Outage(now, 0, recentError));
        if (recentError == null) {
            if (outage) {
                var start = outages.removeLast();
                outages.add(new Outage(start.failedAt, now, start.reason));
            }
            lastSuccess = now;
            received = window.plays.size();
            skipped = window.skipped;
            var first = cutoff(today);
            for (var track : window.plays) {
                var date = date(track.time);
                if (date.isAfter(today)) {
                    skipped++;
                    received--;
                    continue;
                }
                var label = date.toString();
                if (date.isBefore(first) || expiredDays.containsKey(label)) {
                    outside++;
                    continue;
                }
                // Reauthorization restores the same account. Never count an overlapping key twice.
                String key = track.id + "@" + track.time;
                if (entries.putIfAbsent(key, new Entry(track, binding)) != null) continue;
                added++;
                var day = summaries.computeIfAbsent(label, k -> new Summary(new HashMap<>(), new int[24], false));
                day.hours[Instant.ofEpochMilli(track.time).atOffset(ZONE).getHour()]++;
                day.songs.compute(
                        track.id, (k, old) -> new Song(track.title, track.artists, old == null ? 1 : old.count + 1));
            }
        }
        var current = YearMonth.from(today);
        mergeReport(current, batch.month(), batch.error("month"), binding, now);
        if (settle) mergeReport(current.minusMonths(1), batch.previous(), batch.error("previous"), binding, now);
    }

    private static boolean nonnegative(Long n) {
        return n == null || n >= 0;
    }

    void mergeReport(YearMonth target, Report report, String error, String binding, long now) {
        var today = date(now);
        boolean live = YearMonth.from(today).equals(target);
        var end = live ? today : target.atEndOfMonth();
        String key = target.toString();
        var valid = new TreeMap<String, Day>();
        if (error == null) {
            if (report == null
                    || !key.equals(report.month)
                    || report.live != live
                    || report.days == null
                    || report.days.isEmpty()
                    || report.days.size() > end.getDayOfMonth()) {
                error = "malformed";
            } else {
                for (var d : report.days) {
                    if (d == null
                            || d.date == null
                            || !d.date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")
                            || !d.date.startsWith(key + "-")
                            || d.date.compareTo(key + "-01") < 0
                            || d.date.compareTo(end.toString()) > 0
                            || d.music == null
                            || d.limited == null
                            || !nonnegative(d.music)
                            || !nonnegative(d.podcast)
                            || !nonnegative(d.audiobook)
                            || valid.put(d.date, d) != null) {
                        error = "malformed";
                        break;
                    }
                }
            }
        }
        if (error == null) {
            for (var d : valid.values()) {
                var old = dates.get(d.date);
                if (old != null && !old.day.limited && d.limited) {
                    error = "limited";
                    continue;
                }
                dates.put(
                        d.date,
                        new Metric(d, live ? "listen_data_realtime_report" : "listen_data_report", now, binding));
            }
            if (error == null && valid.size() < end.getDayOfMonth()) error = "partial";
        }
        reports.put(key, new Attempt(end.toString(), error, now));
    }

    private Coverage coverage() {
        if (reports.isEmpty()) return new Coverage(null, null, 0, 0, 0, List.of(), Map.of());
        var from = YearMonth.parse(reports.firstKey()).atDay(1);
        var end = LocalDate.parse(reports.lastEntry().getValue().end);
        var gaps = new ArrayList<Span>();
        var issues = new TreeMap<String, String>();
        reports.forEach((k, v) -> {
            if (v.error != null) issues.put(k, v.error);
        });
        int provisional = 0, limited = 0;
        LocalDate missing = null;
        for (var d = from; !d.isAfter(end); d = d.plusDays(1)) {
            var metric = dates.get(d.toString());
            if (metric == null) {
                if (missing == null) missing = d;
            } else {
                if (missing != null) {
                    gaps.add(new Span(missing.toString(), d.minusDays(1).toString()));
                    missing = null;
                }
                if ("listen_data_realtime_report".equals(metric.source)) provisional++;
                if (metric.day.limited) limited++;
            }
        }
        if (missing != null) gaps.add(new Span(missing.toString(), end.toString()));
        return new Coverage(from.toString(), end.toString(), dates.size(), provisional, limited, gaps, issues);
    }

    Page page(int requested, LocalDate today) {
        return page(requested, today, ListeningIndex.prepare(this, today));
    }

    Page page(int requested, LocalDate today, ListeningIndex index) {
        int total = index.recent().size();
        int page = Math.min(requested, Math.max(1, (total + SIZE - 1) / SIZE));
        var rows = List.copyOf(index.recent().subList((page - 1) * SIZE, Math.min(page * SIZE, total)));
        int expired = expiredDays.size();
        return new Page(
                retention,
                version,
                today.toString(),
                page,
                SIZE,
                total,
                rows,
                lastAttempt,
                lastSuccess,
                recentError,
                received,
                skipped,
                added,
                outside,
                expired,
                index.days().size() + expired,
                outages.reversed().stream().limit(20).toList(),
                coverage());
    }
}
