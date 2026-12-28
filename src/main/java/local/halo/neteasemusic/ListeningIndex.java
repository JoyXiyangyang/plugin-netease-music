package local.halo.neteasemusic;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import local.halo.neteasemusic.ListeningHistory.Track;

// Built once, before publication. Consecutive Beijing dates occupy disjoint slices
// of the same immutable list. Never expose the backing history to a writer.
record ListeningIndex(List<Track> recent, Map<LocalDate, List<Track>> days) {
    static ListeningIndex prepare(ListeningHistory history, LocalDate today) {
        history.prune(today);
        var sorted = history.entries.values().stream()
                .map(ListeningHistory.Entry::track)
                .filter(t -> !ListeningHistory.date(t.time()).isAfter(today))
                .map(t -> new Track(t.id(), t.time(), t.title(), List.copyOf(t.artists())))
                .sorted(Comparator.comparingLong(Track::time).reversed().thenComparing(Track::id))
                .toList();
        var days = new HashMap<LocalDate, List<Track>>();
        for (int i = 0; i < sorted.size(); ) {
            LocalDate day = ListeningHistory.date(sorted.get(i).time());
            long start = day.atStartOfDay().toInstant(ListeningHistory.ZONE).toEpochMilli();
            int first = i++;
            while (i < sorted.size() && sorted.get(i).time() >= start) i++;
            days.put(day, sorted.subList(first, i));
        }
        return new ListeningIndex(sorted, Map.copyOf(days));
    }

    List<Track> tracks(LocalDate day) {
        return day == null ? recent : days.getOrDefault(day, List.of());
    }
}
