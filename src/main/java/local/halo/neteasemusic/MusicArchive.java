package local.halo.neteasemusic;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

// Stored inside the encrypted account only. A single update commits all successful sections
// and records which sections still refer to an earlier observation.
public record MusicArchive(
        int minutes,
        boolean publishWeek,
        long lastAttempt,
        String source,
        Section<Profile> profile,
        Section<List<Track>> week,
        Section<List<Track>> all,
        Section<List<Playlist>> playlists,
        Section<List<String>> likes,
        Visibility visibility) {
    public MusicArchive {
        // Read M2's original opt-in without granting any new access on upgrade.
        if (visibility == null) visibility = Visibility.legacy(publishWeek);
        publishWeek = visibility.api().contains("week") && visibility.finder().contains("week");
    }

    public record Profile(String nickname, String avatar, Integer level, Long listenSongs) {}

    public record Track(
            int rank,
            String id,
            String title,
            String artists,
            Long playCount,
            String cover,
            List<ListeningHistory.Artist> credits) {
        public Track(int rank, String id, String title, String artists, Long playCount, String cover) {
            this(rank, id, title, artists, playCount, cover, null);
        }
    }

    public record Playlist(String id, String title, boolean owned, Long trackCount, String cover) {}

    public record Section<T>(T data, long updatedAt, String error) {
        static <T> Section<T> initial() {
            return new Section<>(null, 0, null);
        }

        Section<T> merge(T value, String error, Predicate<T> valid, long now) {
            if ("denied".equals(error)) return new Section<>(null, 0, "denied");
            if (error != null) return new Section<>(data, updatedAt, error);
            if (value == null || !valid.test(value)) return new Section<>(data, updatedAt, "malformed");
            return new Section<>(value, now, null);
        }
    }

    record Batch(
            String phase,
            String uid,
            Map<String, String> errors,
            Profile profile,
            List<Track> week,
            List<Track> all,
            List<Playlist> playlists,
            List<String> likes,
            ListeningHistory.Window recent,
            ListeningHistory.Report month,
            ListeningHistory.Report previous) {
        Batch(
                String phase,
                String uid,
                Map<String, String> errors,
                Profile profile,
                List<Track> week,
                List<Track> all,
                List<Playlist> playlists,
                List<String> likes) {
            this(phase, uid, errors, profile, week, all, playlists, likes, null, null, null);
        }

        private static final Set<String> REASONS = Set.of(
                "unavailable",
                "timeout",
                "malformed",
                "denied",
                "limited",
                "limit",
                "different",
                "configuration",
                "missing",
                "conflict");

        String error(String key) {
            if (errors == null) return "malformed";
            String value = errors.getOrDefault(key, errors.get("*"));
            return value == null || REASONS.contains(value) ? value : "unavailable";
        }

        static Batch failure(String reason) {
            return new Batch("failed", null, Map.of("*", reason), null, null, null, null, null);
        }

        @Override
        public String toString() {
            return "Batch[redacted]";
        }
    }

    static MusicArchive empty() {
        return new MusicArchive(
                0,
                false,
                0,
                null,
                Section.initial(),
                Section.initial(),
                Section.initial(),
                Section.initial(),
                Section.initial(),
                Visibility.legacy(false));
    }

    MusicArchive settings(int interval, boolean visible) {
        return settings(interval, Visibility.legacy(visible));
    }

    MusicArchive settings(int interval, Visibility scopes) {
        if (!Set.of(0, 1, 15, 30, 60, 360, 1440).contains(interval)) throw new AccountService.Failure("settings");
        return new MusicArchive(interval, false, lastAttempt, source, profile, week, all, playlists, likes, scopes);
    }

    public long nextRun() {
        if (minutes == 0 || lastAttempt == 0) return 0;
        return lastAttempt + Duration.ofMinutes(minutes).toMillis();
    }

    boolean due(long now) {
        return minutes > 0 && (lastAttempt == 0 || now >= nextRun());
    }

    private static boolean id(String value) {
        return value != null && value.matches("[1-9][0-9]{0,19}");
    }

    private static boolean text(String value) {
        return value != null && !value.isBlank() && value.length() <= 256;
    }

    private static boolean tracks(List<Track> rows) {
        if (rows.size() > 100) return false;
        int rank = 1;
        for (Track track : rows) {
            if (track == null
                    || !id(track.id)
                    || !text(track.title)
                    || track.artists == null
                    || track.rank != rank++
                    || (track.credits != null
                            && (track.credits.size() > 50
                                    || !track.credits.stream()
                                            .allMatch(a ->
                                                    a != null && (a.id() == null || id(a.id())) && text(a.name()))))
                    || (track.playCount != null && (track.playCount < 0 || track.playCount > 9007199254740991L)))
                return false;
        }
        return true;
    }

    MusicArchive merge(Batch data, long now, String trigger) {
        return new MusicArchive(
                minutes,
                false,
                now,
                trigger,
                profile.merge(
                        data.profile,
                        data.error("profile"),
                        p -> text(p.nickname)
                                && (p.level == null || p.level >= 0)
                                && (p.listenSongs == null || p.listenSongs >= 0),
                        now),
                week.merge(data.week, data.error("week"), MusicArchive::tracks, now),
                all.merge(data.all, data.error("all"), MusicArchive::tracks, now),
                playlists.merge(
                        data.playlists,
                        data.error("playlists"),
                        rows -> rows.size() <= 1000
                                && rows.stream()
                                        .allMatch(p -> p != null
                                                && id(p.id)
                                                && text(p.title)
                                                && (p.trackCount == null || p.trackCount >= 0)),
                        now),
                likes.merge(
                        data.likes,
                        data.error("likes"),
                        ids -> ids.size() <= 10000 && ids.stream().allMatch(MusicArchive::id),
                        now),
                visibility.after(data));
    }

    @Override
    public String toString() {
        return "MusicArchive[redacted]";
    }
}
