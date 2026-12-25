package local.halo.neteasemusic;

import java.util.HashSet;
import java.util.Set;

// Every output has an explicit allow-list. An empty page list disables /music.
public record Visibility(Set<String> page, Set<String> api, Set<String> finder) {
    private static final Set<String> FIELDS = Set.of(
            "nickname",
            "avatar",
            "level",
            "listenSongs",
            "week",
            "all",
            "playCounts",
            "created",
            "collected",
            "likeCount",
            "likes",
            "artwork",
            "recent",
            "playTime",
            "artists",
            "daily",
            "dayTracks",
            "calendar",
            "trends",
            "annual");

    public Visibility {
        page = checked(page, true);
        api = checked(api, false);
        finder = checked(finder, false);
    }

    private static final Set<String> YEAR_DETAILS =
            Set.of("annualMonths", "annualHours", "annualSongs", "annualArtists");

    private static Set<String> checked(Set<String> fields, boolean page) {
        if (fields == null) throw new AccountService.Failure("settings");
        for (String field : fields) {
            if (FIELDS.contains(field)) continue;
            if (!page || !fields.contains("annual") || !YEAR_DETAILS.contains(field))
                throw new AccountService.Failure("settings");
        }
        return Set.copyOf(fields);
    }

    static Visibility legacy(boolean enabled) {
        Set<String> fields = enabled ? Set.of("week", "playCounts") : Set.of();
        return new Visibility(Set.of(), fields, fields);
    }

    private Set<String> exclude(Set<String> original, Set<String> keys) {
        var selected = new HashSet<>(original);
        selected.removeAll(keys);
        if (!selected.contains("week") && !selected.contains("all")) selected.remove("playCounts");
        return selected;
    }

    private Visibility without(Set<String> fields) {
        return new Visibility(exclude(page, fields), exclude(api, fields), exclude(finder, fields));
    }

    Visibility after(MusicArchive.Batch data) {
        var revoked = new HashSet<String>();
        if ("denied".equals(data.error("profile")))
            revoked.addAll(Set.of("nickname", "avatar", "level", "listenSongs"));
        if ("denied".equals(data.error("week"))) revoked.add("week");
        if ("denied".equals(data.error("all"))) revoked.add("all");
        if ("denied".equals(data.error("playlists"))) revoked.addAll(Set.of("created", "collected"));
        if ("denied".equals(data.error("likes"))) revoked.addAll(Set.of("likes", "likeCount"));
        return revoked.isEmpty() ? this : without(revoked);
    }
}
