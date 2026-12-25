package local.halo.neteasemusic;

import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import local.halo.neteasemusic.MusicFinder.Annual;

/** Page-only annual data. Never attach an administrative report to the template. */
public record MusicYearPage(
        Annual summary,
        int days,
        List<Month> months,
        List<Hour> hours,
        List<Entry> songs,
        boolean songSample,
        List<Entry> artists) {
    public record Month(
            int number,
            int days,
            int reports,
            int recorded,
            int pending,
            int limited,
            Integer active,
            String music,
            Long plays,
            int musicHeight,
            int playHeight) {}

    public record Hour(int hour, long plays, int height, boolean peak) {}

    public record Entry(int rank, String name, String credits, long plays) {}

    static MusicYearPage project(Annual summary, ListeningYear.Report report, Set<String> grants) {
        var songs = grants.contains("annualSongs")
                ? report.songs().stream()
                        .map(s -> new Entry(s.rank(), s.title(), String.join(" / ", s.artists()), s.plays()))
                        .toList()
                : null;
        var artists = grants.contains("annualArtists")
                ? report.artists().stream()
                        .limit(10)
                        .map(a -> new Entry(a.rank(), a.name() == null ? "未知歌手" : a.name(), null, a.plays()))
                        .toList()
                : null;
        return new MusicYearPage(
                summary,
                report.coverage().days(),
                grants.contains("annualMonths") ? months(report.months()) : null,
                grants.contains("annualHours") ? hours(report.hours()) : null,
                songs,
                songs != null && !songs.isEmpty() && songs.stream().allMatch(s -> s.rank() == 1),
                artists);
    }

    private static int height(double value, double peak) {
        return value == 0 ? 0 : Math.max(1, (int) Math.round(100 * value / peak));
    }

    private static double duration(ListeningYear.Month m) {
        return m.musicRaw() == null ? 0 : Double.parseDouble(m.musicRaw());
    }

    private static List<Month> months(List<ListeningYear.Month> months) {
        double music =
                months.stream().mapToDouble(MusicYearPage::duration).max().orElse(0);
        long plays = months.stream()
                .mapToLong(m -> m.plays() == null ? 0 : m.plays())
                .max()
                .orElse(0);
        return months.stream()
                .map(m -> new Month(
                        Integer.parseInt(m.month().substring(5)),
                        m.days(),
                        m.reported().size(),
                        m.recorded().size(),
                        m.provisional(),
                        m.limited().size(),
                        m.reported().isEmpty() && m.recorded().isEmpty() ? null : m.active(),
                        m.musicRaw(),
                        m.plays(),
                        height(duration(m), music),
                        m.plays() == null ? 0 : height(m.plays(), plays)))
                .toList();
    }

    private static List<Hour> hours(List<Long> counts) {
        long peak = counts.stream().mapToLong(Long::longValue).max().orElse(0);
        return IntStream.range(0, counts.size())
                .mapToObj(
                        h -> new Hour(h, counts.get(h), height(counts.get(h), peak), peak > 0 && counts.get(h) == peak))
                .toList();
    }
}
