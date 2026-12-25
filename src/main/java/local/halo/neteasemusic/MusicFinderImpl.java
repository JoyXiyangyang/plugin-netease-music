package local.halo.neteasemusic;

import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import run.halo.app.theme.finders.Finder;

@Component
@Finder("neteaseMusicFinder")
public class MusicFinderImpl implements MusicFinder {
    private final PublicMusic music;

    public MusicFinderImpl(PublicMusic music) {
        this.music = music;
    }

    private Mono<PublicMusic.View> read() {
        return music.read(PublicMusic.Output.FINDER);
    }

    @Override
    public Mono<Plays> getRecent(int page, int size) {
        return music.listening(PublicMusic.Output.FINDER, "recent", h -> h.recent(page, size));
    }

    @Override
    public Mono<Plays> getDayTracks(String date, int page, int size) {
        return music.listening(PublicMusic.Output.FINDER, "dayTracks", h -> h.dayTracks(date, page, size));
    }

    @Override
    public Mono<Artists> getArtists(String period, String month, int page) {
        return music.listening(PublicMusic.Output.FINDER, "artists", h -> h.artists(period, month, page));
    }

    @Override
    public Mono<Daily> getDaily(String date) {
        return music.listening(PublicMusic.Output.FINDER, "daily", h -> h.daily(date));
    }

    @Override
    public Mono<Series> getCalendar(String period, String metric) {
        return music.listening(PublicMusic.Output.FINDER, "calendar", h -> h.calendar(period, metric));
    }

    @Override
    public Mono<Series> getTrends(String from, String through, String metric) {
        return music.listening(PublicMusic.Output.FINDER, "trends", h -> h.trends(from, through, metric));
    }

    @Override
    public Mono<Annual> getAnnual(String year) {
        return music.listening(PublicMusic.Output.FINDER, "annual", h -> h.annual(year));
    }

    @Override
    public Mono<Profile> getProfile() {
        return read().mapNotNull(PublicMusic.View::profile);
    }

    @Override
    public Mono<Ranking> getTopTracks(String period) {
        return getTopTracks(period, 1, 100);
    }

    @Override
    public Mono<Ranking> getTopTracks(String period, int page, int size) {
        return read().mapNotNull(view -> view.top(period, page, size));
    }

    @Override
    public Mono<Ranking> getLikedTracks(int page, int size) {
        return read().mapNotNull(view -> view.liked(page, size));
    }

    @Override
    public Mono<Playlists> getPlaylists(String type, int page, int size) {
        return read().mapNotNull(view -> view.playlists(type, page, size));
    }
}
