package local.halo.neteasemusic;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import local.halo.neteasemusic.ListeningHistory.Song;

// Build an annual view of one already-pruned account. Upstream year counters
// never enter the calculations for observed plays or reported daily music.
final class ListeningYear {
    private ListeningYear() {}

    record Month(
            String month,
            int days,
            List<Integer> reported,
            List<Integer> recorded,
            List<Integer> limited,
            int provisional,
            int positive,
            int active,
            String musicRaw,
            Long plays,
            boolean reportIssue) {}

    record Coverage(
            int days,
            int reported,
            int positive,
            int provisional,
            int limited,
            int recorded,
            int expired,
            int both,
            int missing,
            Integer active) {}

    record TopSong(int rank, String title, List<String> artists, long plays) {}

    record Report(
            String year,
            String from,
            String through,
            String today,
            List<String> availableYears,
            Coverage coverage,
            String musicRaw,
            List<Month> months,
            Long plays,
            Integer distinctSongs,
            Integer knownArtists,
            long incompleteCredits,
            List<Long> hours,
            List<TopSong> songs,
            List<ListeningStatistics.RankedArtist> artists,
            boolean recentIssue,
            ListeningHistory.Footprint footprint,
            long footprintsAt)
            implements AccountService.View {}

    static Report build(ListeningStatistics stats, ListeningHistory h, String year) {
        if (!year.matches("[0-9]{4}")) throw new AccountService.Failure("settings");
        var series = stats.insights().calendar(year);
        var period = series.current();
        var from = LocalDate.parse(period.from());
        var through = LocalDate.parse(period.through());
        var artists = stats.yearlyArtists(from, through);
        var observations = artists.observations();
        var songs = new HashMap<>(h.annualSongs.getOrDefault(year, Map.of()));
        var hours = new long[24];
        var months = new ArrayList<Month>();
        int active = 0, both = 0, missing = 0, reported = 0, positive = 0, limited = 0, provisional = 0;
        var music = BigInteger.ZERO;
        int offset = 0;
        while (offset < period.days().size()) {
            var first = from.plusDays(offset);
            int days = Math.min(first.lengthOfMonth(), period.days().size() - offset);
            var usable = new ArrayList<Integer>();
            var recorded = new ArrayList<Integer>();
            var capped = new ArrayList<Integer>();
            int pending = 0, nonzero = 0, seen = 0;
            long plays = 0;
            var raw = BigInteger.ZERO;
            for (int i = 1; i <= days; i++) {
                var d = period.days().get(offset++);
                boolean report = d.musicDurationRaw() != null && !d.limited();
                boolean observed = d.recordedPlays() != null;
                if (d.limited()) capped.add(i);
                if (report) {
                    usable.add(i);
                    raw = raw.add(BigInteger.valueOf(d.musicDurationRaw()));
                    if (d.provisional()) pending++;
                    if (d.musicDurationRaw() > 0) nonzero++;
                }
                if (observed) {
                    recorded.add(i);
                    plays += d.recordedPlays();
                    var counts = stats.totals(d.date()).hours();
                    for (int j = 0; j < hours.length; j++) hours[j] += counts[j];
                    // Expired dates have already contributed to annualSongs during pruning.
                    if (!d.expired())
                        h.summaries
                                .get(d.date())
                                .songs()
                                .forEach((id, song) -> songs.merge(
                                        id,
                                        song,
                                        (old, next) -> new Song(
                                                next.title(),
                                                next.artists(),
                                                Math.addExact(old.count(), next.count()))));
                }
                if ((report && d.musicDurationRaw() > 0) || (observed && d.recordedPlays() > 0)) seen++;
                if (report && observed) both++;
                if (!report && !observed && !d.limited()) missing++;
            }
            var month = first.toString().substring(0, 7);
            var attempt = h.reports.get(month);
            months.add(new Month(
                    month,
                    days,
                    usable,
                    recorded,
                    capped,
                    pending,
                    nonzero,
                    seen,
                    usable.isEmpty() ? null : raw.toString(),
                    recorded.isEmpty() ? null : plays,
                    attempt != null && attempt.error() != null));
            active += seen;
            music = music.add(raw);
            reported += usable.size();
            limited += capped.size();
            provisional += pending;
            positive += nonzero;
        }
        var scope = new Coverage(
                period.days().size(),
                reported,
                positive,
                provisional,
                limited,
                observations.days(),
                observations.expiredDays(),
                both,
                missing,
                reported + observations.days() == 0 ? null : active);
        var years = new TreeSet<String>(Comparator.reverseOrder());
        years.addAll(h.footprints.keySet());
        h.summaries.keySet().stream()
                .filter(date -> date.compareTo(series.today()) <= 0)
                .forEach(date -> years.add(date.substring(0, 4)));
        h.expiredDays.keySet().forEach(date -> years.add(date.substring(0, 4)));
        h.dates.keySet().forEach(date -> years.add(date.substring(0, 4)));
        return new Report(
                year,
                period.from(),
                period.through(),
                series.today(),
                List.copyOf(years),
                scope,
                reported == 0 ? null : music.toString(),
                months,
                observations.plays(),
                songs.isEmpty() ? null : songs.size(),
                artists.total() == 0 ? null : artists.total(),
                observations.incompleteCredits(),
                observations.days() == 0
                        ? List.of()
                        : java.util.Arrays.stream(hours).boxed().toList(),
                top(songs),
                artists.rows(),
                h.recentError != null,
                h.footprints.get(year),
                h.footprintsAt);
    }

    private static List<TopSong> top(Map<String, Song> songs) {
        var ordered = songs.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, Song>>comparingInt(
                                e -> e.getValue().count())
                        .reversed()
                        .thenComparingInt(e -> e.getKey().length())
                        .thenComparing(Map.Entry::getKey))
                .limit(10)
                .toList();
        var result = new ArrayList<TopSong>();
        int rank = 0, previous = -1;
        for (var e : ordered) {
            var song = e.getValue();
            if (song.count() != previous) rank = result.size() + 1;
            previous = song.count();
            var names = song.artists().stream()
                    .map(a -> a.name() == null ? "未知歌手" : a.name())
                    .toList();
            result.add(new TopSong(rank, song.title(), names, previous));
        }
        return result;
    }
}
