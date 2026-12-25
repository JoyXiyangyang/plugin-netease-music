package local.halo.neteasemusic;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.Set;
import local.halo.neteasemusic.MusicFinder.*;

// This object never reaches a template or serializer. Every accessor checks its own
// grant, even when several are queried from the same history snapshot for /music.
final class PublicListening {
    static final Set<String> SECTIONS =
            Set.of("recent", "dayTracks", "artists", "daily", "calendar", "trends", "annual");
    private final ListeningStatistics stats;
    private final ListeningHistory history;
    private final Set<String> fields;
    private final LocalDate today;

    PublicListening(ListeningStatistics stats, ListeningHistory history, LocalDate today, Set<String> fields) {
        this.stats = stats;
        this.history = history;
        this.today = today;
        this.fields = fields;
    }

    LocalDate today() {
        return today;
    }

    boolean allowed(String key) {
        return fields.contains(key);
    }

    static AccountService.Failure invalid() {
        return new AccountService.Failure("settings");
    }

    private LocalDate parse(String input) {
        if (input == null) return today;
        try {
            var d = LocalDate.parse(input);
            if (input.length() != 10 || d.getYear() < 2010 || d.isAfter(today)) throw invalid();
            return d;
        } catch (DateTimeParseException e) {
            throw invalid();
        }
    }

    Plays recent(int page, int size) {
        if (!allowed("recent")) return null;
        return plays(null, page, size);
    }

    Plays dayTracks(String date, int page, int size) {
        if (!allowed("dayTracks")) return null;
        return plays(parse(date), page, size);
    }

    private Plays plays(LocalDate date, int page, int size) {
        if (!PublicMusic.validPage(page, size)) throw invalid();
        boolean expired = date != null && history.expiredDays.containsKey(date.toString());
        boolean showTime = allowed("playTime");
        var rows = history.entries.values().stream()
                .map(ListeningHistory.Entry::track)
                .filter(t -> !expired
                        && !ListeningHistory.date(t.time()).isAfter(today)
                        && (date == null || ListeningHistory.date(t.time()).equals(date)))
                .sorted(Comparator.comparingLong(ListeningHistory.Track::time)
                        .reversed()
                        .thenComparing(ListeningHistory.Track::id))
                .toList();
        var tracks = rows.stream()
                .skip((long) (page - 1) * size)
                .limit(size)
                .map(t -> new Play(
                        t.title(),
                        t.artists().stream()
                                .map(a -> a.name() == null ? "未知歌手" : a.name())
                                .toList(),
                        showTime
                                ? java.time.Instant.ofEpochMilli(t.time())
                                        .atOffset(ListeningHistory.ZONE)
                                        .toString()
                                : null))
                .toList();
        return new Plays(
                date == null ? null : date.toString(),
                tracks,
                rows.size(),
                page,
                size,
                expired,
                expired ? "当日明细已过期" : "仅包含已获取且仍在保留期内的记录");
    }

    Artists artists(String period, String month, int page) {
        if (!allowed("artists")) return null;
        if (!Set.of("7d", "30d", "90d", "month", "history").contains(period) || !PublicMusic.validPage(page, 10))
            throw invalid();
        var ranking = stats.artists(period, month, String.valueOf(page), MusicArchive.empty());
        var o = ranking.observations();
        var items = ranking.rows().stream()
                .map(a -> new Artist(a.rank(), a.name() == null ? "未知歌手" : a.name(), a.plays(), a.observedDays()))
                .toList();
        return new Artists(
                o.from(),
                o.through(),
                o.days(),
                items,
                ranking.total(),
                ranking.page(),
                ranking.size(),
                "仅统计已获取记录中的可识别歌手，合唱分别计入");
    }

    Daily daily(String date) {
        if (!allowed("daily")) return null;
        var d = stats.day(parse(date));
        boolean reported = d.musicDurationRaw() != null;
        boolean observed = d.recordedPlays() != null;
        return new Daily(
                d.date(),
                d.recordedPlays(),
                d.distinctSongs(),
                d.knownArtists(),
                d.limited() ? null : d.musicDurationRaw(),
                d.limited(),
                d.provisional(),
                d.incompleteCredits() != null && d.incompleteCredits() > 0,
                observed ? (reported ? "分日报表与部分播放记录" : "仅有部分播放记录") : (reported ? "仅有分日报表" : "当日数据缺失"));
    }

    Series calendar(String period, String metric) {
        if (!allowed("calendar")) return null;
        return series(stats.insights().calendar(period).current(), metric, 4);
    }

    Series trends(String from, String through, String metric) {
        if (!allowed("trends")) return null;
        return series(stats.insights().trends(from, through, "none").current(), metric, 100);
    }

    private Long value(ListeningStatistics.Day d, String metric) {
        Number n =
                switch (metric) {
                    case "music" -> d.limited() ? null : d.musicDurationRaw();
                    case "plays" -> d.recordedPlays();
                    case "songs" -> d.distinctSongs();
                    case "artists" -> d.knownArtists();
                    default -> throw invalid();
                };
        return n == null ? null : n.longValue();
    }

    // Heatmaps and trends convey relative activity, not a copy of the daily endpoint.
    private Series series(ListeningInsights.Period p, String metric, int scale) {
        boolean music = "music".equals(metric);
        double peak = p.days().stream()
                .map(d -> value(d, metric))
                .filter(java.util.Objects::nonNull)
                .mapToLong(Long::longValue)
                .max()
                .orElse(0);
        var points = p.days().stream()
                .map(d -> {
                    Long n = value(d, metric);
                    Integer level = null;
                    if (n != null) {
                        double ratio = peak > 0 ? n / peak : 0;
                        level = scale == 4
                                ? (int) Math.ceil(Math.sqrt(ratio) * 4)
                                : n == 0 ? 0 : Math.max(1, (int) Math.round(ratio * 100));
                    }
                    return new Point(d.date(), level, music && d.provisional(), music && d.limited());
                })
                .toList();
        return new Series(
                p.from(), p.through(), metric, scale, points, music ? "分日音乐时长的相对强度，零值不代表未播放" : "仅按已获取记录计算相对强度");
    }

    Annual annual(String year) {
        return allowed("annual") ? summary(stats.annual(year)) : null;
    }

    MusicYearPage yearPage(String year) {
        if (!allowed("annual")) return null;
        var report = stats.annual(year);
        return MusicYearPage.project(summary(report), report, fields);
    }

    private static Annual summary(ListeningYear.Report a) {
        var c = a.coverage();
        var f = a.footprint();
        return new Annual(
                a.year(),
                a.from(),
                a.through(),
                c.active(),
                c.reported(),
                c.recorded(),
                c.provisional(),
                c.limited(),
                a.musicRaw(),
                a.plays(),
                a.distinctSongs(),
                a.knownArtists(),
                f == null ? null : f.playNum(),
                f == null ? null : f.playDuration(),
                "按可用分日报表与部分播放记录统计活跃日，网易云足迹另列，时长单位未确认");
    }
}
