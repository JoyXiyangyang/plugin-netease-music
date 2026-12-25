package local.halo.neteasemusic;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import local.halo.neteasemusic.MusicFinder.*;
import org.springframework.web.reactive.function.server.ServerRequest;

// Only the public projections and display helpers enter the page model.
public record MusicJournal(
        Plays recent,
        Artists artists,
        Daily daily,
        Plays dayTracks,
        Series calendar,
        Series trends,
        Annual annual,
        MusicYearPage yearPage,
        String today,
        String date,
        String month,
        int offset,
        String previousMonth,
        String nextMonth,
        String previousYear,
        String nextYear,
        int days,
        String metric,
        String metricLabel,
        List<Segment> segments,
        List<Dot> dots,
        int usable,
        int pending) {
    public record Segment(String coordinates, String areaCoordinates) {}

    public record Dot(int x, int y, String label) {}

    private static int page(ServerRequest r, String key) {
        return PublicEndpoint.number(r.queryParam(key).orElse("1"));
    }

    private static void valid(int page, int size, int total) {
        if (page < 1 || page > 1 && (page - 1) * size >= total) throw PublicListening.invalid();
    }

    static MusicJournal build(PublicListening h, ServerRequest r) {
        var today = h.today();
        String date = r.queryParam("date")
                .orElseGet(
                        () -> r.queryParam("month").map(month -> month + "-01").orElse(today.toString()));
        String month = r.queryParam("month").orElse(date.length() == 10 ? date.substring(0, 7) : "");
        String metric = r.queryParam("metric").orElse("music");
        String metricLabel =
                switch (metric) {
                    case "music" -> "音乐时长";
                    case "plays" -> "已记录次数";
                    case "songs" -> "不同歌曲";
                    case "artists" -> "已识别歌手";
                    default -> throw PublicListening.invalid();
                };
        int days = PublicEndpoint.number(r.queryParam("days").orElse("30"));
        if (days != 7 && days != 30 && days != 90 && days != 365) throw PublicListening.invalid();
        var recent = h.recent(page(r, "recentPage"), 8);
        if (recent != null) valid(recent.page(), recent.size(), recent.total());
        var artists = h.artists("90d", null, page(r, "artistPage"));
        if (artists != null) valid(page(r, "artistPage"), artists.size(), artists.total());
        var daily = h.daily(date);
        var tracks = h.dayTracks(date, page(r, "dayPage"), 8);
        if (tracks != null) valid(tracks.page(), tracks.size(), tracks.total());
        if (month.length() != 7) throw PublicListening.invalid();
        var calendar = h.calendar(month, metric);
        var ym = calendar == null ? YearMonth.from(today) : YearMonth.parse(month);
        var previous = ym.isAfter(YearMonth.of(2010, 1)) ? ym.minusMonths(1).toString() : null;
        var next = ym.isBefore(YearMonth.from(today)) ? ym.plusMonths(1).toString() : null;
        var trends = h.trends(today.minusDays(days - 1L).toString(), today.toString(), metric);
        var yearPage = h.yearPage(r.queryParam("year").orElse(null));
        var annual = yearPage == null ? null : yearPage.summary();
        int year = annual == null ? today.getYear() : Integer.parseInt(annual.year());
        var segments = new ArrayList<Segment>();
        var dots = new ArrayList<Dot>();
        int pending = 0;
        if (trends != null) {
            var line = new ArrayList<Dot>();
            int index = 0;
            for (var p : trends.points()) {
                int x = (int) Math.round(1000.0 * index++ / (days - 1));
                if (p.provisional()) pending++;
                if (p.value() == null) {
                    add(segments, line);
                    continue;
                }
                int y = 108 - p.value();
                var dot = new Dot(x, y, p.date() + " · " + p.value() + (p.provisional() ? " · 待结算" : ""));
                dots.add(dot);
                line.add(dot);
            }
            add(segments, line);
        }
        return new MusicJournal(
                recent,
                artists,
                daily,
                tracks,
                calendar,
                trends,
                annual,
                yearPage,
                today.toString(),
                daily != null || tracks != null ? date : today.toString(),
                ym.toString(),
                ym.atDay(1).getDayOfWeek().getValue(),
                previous,
                next,
                year > 2010 ? String.valueOf(year - 1) : null,
                year < today.getYear() ? String.valueOf(year + 1) : null,
                days,
                metric,
                metricLabel,
                segments,
                dots,
                dots.size(),
                pending);
    }

    private static void add(List<Segment> segments, List<Dot> line) {
        if (line.isEmpty()) return;
        var points = new java.util.StringJoiner(" ");
        for (var dot : line) points.add(dot.x() + "," + dot.y());
        // Close each run at zero independently. Missing days must interrupt the fill too.
        var area = line.getFirst().x() + ",108 " + points + " " + line.getLast().x() + ",108";
        segments.add(new Segment(points.toString(), area));
        line.clear();
    }
}
