package local.halo.neteasemusic;

import java.util.HashMap;
import java.util.List;
import java.util.Set;
import local.halo.neteasemusic.MusicFinder.Playlist;
import local.halo.neteasemusic.MusicFinder.Playlists;
import local.halo.neteasemusic.MusicFinder.Profile;
import local.halo.neteasemusic.MusicFinder.Ranking;
import local.halo.neteasemusic.MusicFinder.Row;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Enforce the same field rules before any data reaches a route, template or response. */
@Component
public class PublicMusic {
    enum Output {
        PAGE,
        API,
        FINDER
    }

    private final AccountStore store;

    private final HistoryStore history;

    public PublicMusic(AccountStore store, HistoryStore history) {
        this.store = store;
        this.history = history;
    }

    private static Set<String> fields(Visibility visibility, Output output) {
        return switch (output) {
            case PAGE -> visibility.page();
            case API -> visibility.api();
            case FINDER -> visibility.finder();
        };
    }

    private Mono<AccountStore.Snapshot> active() {
        return store.read()
                .filter(s -> s.credential() != null && !s.credential().expired());
    }

    private <T> Mono<T> guarded(
            AccountStore.Snapshot snapshot,
            Set<String> fields,
            java.util.function.Function<PublicListening, T> select) {
        var account = snapshot.credential();
        var epoch = history.epoch();
        return history.statistics(account.uid(), account.binding(), stats -> select.apply(stats.publication(fields)))
                .materialize()
                .flatMap(result -> active().filter(s -> (!result.isOnNext() || epoch.equals(history.epoch()))
                                && snapshot.revision().equals(s.revision())
                                && account.binding().equals(s.credential().binding())
                                && account.uid().equals(s.credential().uid())
                                && account.archive()
                                        .visibility()
                                        .equals(s.credential().archive().visibility()))
                        .map(s -> result))
                .dematerialize();
    }

    <T> Mono<T> listening(Output output, String key, java.util.function.Function<PublicListening, T> select) {
        return active().onErrorResume(e -> Mono.empty())
                .flatMap(s -> {
                    var allowed = fields(s.credential().archive().visibility(), output);
                    if (!allowed.contains(key)) return Mono.empty();
                    return guarded(s, allowed, select);
                })
                .onErrorResume(e -> output == Output.API
                                && e instanceof AccountService.Failure
                                && ("settings".equals(e.getMessage()) || "storage".equals(e.getMessage()))
                        ? Mono.error(e)
                        : Mono.empty());
    }

    <T> Mono<T> page(java.util.function.BiFunction<View, PublicListening, T> render) {
        return active().flatMap(s -> {
                    var archive = s.credential().archive();
                    var allowed = archive.visibility().page();
                    var view = project(archive, allowed);
                    if (java.util.Collections.disjoint(allowed, PublicListening.SECTIONS)) {
                        return view.visible() ? Mono.justOrEmpty(render.apply(view, null)) : Mono.empty();
                    }
                    return guarded(s, allowed, h -> render.apply(view, h));
                })
                .onErrorResume(e -> Mono.empty());
    }

    Mono<View> read(Output output) {
        return active().map(s -> s.credential().archive())
                .map(archive -> project(archive, fields(archive.visibility(), output)))
                .filter(View::visible)
                .onErrorResume(ignored -> Mono.empty());
    }

    static boolean validPage(int page, int size) {
        return page > 0 && page <= 10000 && size > 0 && size <= 100;
    }

    record View(Profile profile, Ranking week, Ranking all, Ranking liked, Playlists created, Playlists collected) {
        boolean visible() {
            return profile != null
                    || week != null
                    || all != null
                    || liked != null
                    || created != null
                    || collected != null;
        }

        private static <T> List<T> slice(List<T> items, int page, int size) {
            int start = Math.min(items.size(), (page - 1) * size);
            return items.subList(start, Math.min(start + size, items.size()));
        }

        private static Ranking ranking(Ranking data, int page, int size) {
            if (data == null || !validPage(page, size)) return null;
            return new Ranking(data.updatedAt(), slice(data.tracks(), page, size), data.total(), page, size);
        }

        Ranking top(String period, int page, int size) {
            return ranking("week".equals(period) ? week : "all".equals(period) ? all : null, page, size);
        }

        Ranking liked(int page, int size) {
            return ranking(liked, page, size);
        }

        Playlists playlists(String type, int page, int size) {
            if (!validPage(page, size)) return null;
            var data = "created".equals(type) ? created : "collected".equals(type) ? collected : null;
            if (data == null) return null;
            return new Playlists(data.updatedAt(), slice(data.items(), page, size), data.total(), page, size);
        }
    }

    static View project(MusicArchive archive, Set<String> fields) {
        return new View(
                profile(archive, fields),
                fields.contains("week") ? ranking(archive.week(), fields) : null,
                fields.contains("all") ? ranking(archive.all(), fields) : null,
                fields.contains("likes") ? liked(archive, fields) : null,
                fields.contains("created") ? playlists(archive.playlists(), true, fields) : null,
                fields.contains("collected") ? playlists(archive.playlists(), false, fields) : null);
    }

    private static Profile profile(MusicArchive a, Set<String> fields) {
        var p = a.profile().data();
        String name = p != null && fields.contains("nickname") ? p.nickname() : null;
        String avatar = p != null && fields.contains("avatar") ? p.avatar() : null;
        Integer level = p != null && fields.contains("level") ? p.level() : null;
        Long songs = p != null && fields.contains("listenSongs") ? p.listenSongs() : null;
        Integer count = fields.contains("likeCount") && a.likes().data() != null
                ? a.likes().data().size()
                : null;
        boolean hasProfile = name != null || avatar != null || level != null || songs != null;
        if (!hasProfile && count == null) return null;
        long updatedAt = Math.max(
                hasProfile ? a.profile().updatedAt() : 0,
                count != null ? a.likes().updatedAt() : 0);
        return new Profile(name, avatar, level, songs, count, updatedAt);
    }

    private static Ranking ranking(MusicArchive.Section<List<MusicArchive.Track>> section, Set<String> fields) {
        if (section.data() == null) return null;
        var rows = section.data().stream()
                .map(track -> new Row(
                        track.rank(),
                        track.title(),
                        track.artists(),
                        fields.contains("playCounts") ? track.playCount() : null,
                        fields.contains("artwork") ? track.cover() : null,
                        null))
                .toList();
        return new Ranking(section.updatedAt(), rows, rows.size(), 1, rows.size());
    }

    private static Ranking liked(MusicArchive archive, Set<String> fields) {
        if (archive.likes().data() == null) return null;
        // M2 stored likes as IDs. Use locally known titles only, without disclosing rank or plays.
        var known = new HashMap<String, MusicArchive.Track>();
        for (var source : List.of(archive.week(), archive.all())) {
            if (source.data() != null) source.data().forEach(track -> known.putIfAbsent(track.id(), track));
        }
        var rows = archive.likes().data().stream()
                .map(id -> {
                    var track = known.get(id);
                    return track == null
                            ? new Row(null, null, null, null, null, id)
                            : new Row(
                                    null,
                                    track.title(),
                                    track.artists(),
                                    null,
                                    fields.contains("artwork") ? track.cover() : null,
                                    id);
                })
                .toList();
        return new Ranking(archive.likes().updatedAt(), rows, rows.size(), 1, rows.size());
    }

    private static Playlists playlists(
            MusicArchive.Section<List<MusicArchive.Playlist>> section, boolean owned, Set<String> fields) {
        if (section.data() == null) return null;
        var rows = section.data().stream()
                .filter(p -> p.owned() == owned)
                .map(p -> new Playlist(
                        p.id(), p.title(), p.trackCount(), fields.contains("artwork") ? p.cover() : null, owned))
                .toList();
        return new Playlists(section.updatedAt(), rows, rows.size(), 1, rows.size());
    }
}
