package local.halo.neteasemusic;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import reactor.core.publisher.Mono;

// Public DTOs are deliberately separate from the persisted archive.
public interface MusicFinder {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Profile(
            String nickname, String avatar, Integer level, Long listenSongs, Integer likeCount, long updatedAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Row(Integer rank, String title, String artists, Long playCount, String cover, String songId) {}

    record Ranking(long updatedAt, List<Row> tracks, int total, int page, int size) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Playlist(String id, String title, Long trackCount, String cover, boolean owned) {}

    record Playlists(long updatedAt, List<Playlist> items, int total, int page, int size) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Play(String title, List<String> artists, String playedAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Plays(String date, List<Play> tracks, int total, int page, int size, boolean expired, String coverage) {}

    record Artist(int rank, String name, long plays, int days) {}

    record Artists(
            String from,
            String through,
            int days,
            List<Artist> items,
            int total,
            int page,
            int size,
            String coverage) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Daily(
            String date,
            Integer recordedPlays,
            Integer distinctSongs,
            Integer knownArtists,
            Long musicDurationRaw,
            boolean limited,
            boolean provisional,
            boolean incompleteCredits,
            String coverage) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Point(String date, Integer value, boolean provisional, boolean limited) {}

    record Series(String from, String through, String metric, int scale, List<Point> points, String coverage) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Annual(
            String year,
            String from,
            String through,
            Integer activeDays,
            int reportDays,
            int recordedDays,
            int provisionalDays,
            int limitedDays,
            String musicRaw,
            Long recordedPlays,
            Integer distinctSongs,
            Integer knownArtists,
            Long footprintPlaysRaw,
            Long footprintDurationRaw,
            String coverage) {}

    Mono<Plays> getRecent(int page, int size);

    Mono<Plays> getDayTracks(String date, int page, int size);

    Mono<Artists> getArtists(String period, String month, int page);

    Mono<Daily> getDaily(String date);

    Mono<Series> getCalendar(String period, String metric);

    Mono<Series> getTrends(String from, String through, String metric);

    Mono<Annual> getAnnual(String year);

    Mono<Profile> getProfile();

    Mono<Ranking> getTopTracks(String period);

    Mono<Ranking> getTopTracks(String period, int page, int size);

    Mono<Ranking> getLikedTracks(int page, int size);

    Mono<Playlists> getPlaylists(String type, int page, int size);
}
