package local.halo.neteasemusic;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;
import run.halo.app.theme.TemplateNameResolver;
import run.halo.app.theme.router.ModelConst;

@Configuration(proxyBeanMethods = false)
public class MusicPageRouter {
    private static final String TEMPLATE = "plugin:plugin-netease-music:music";
    private static final int TRACK_SIZE = 12;
    private static final int LIST_SIZE = 8;
    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"));

    private final TemplateNameResolver templates;
    private final PublicMusic music;

    public MusicPageRouter(TemplateNameResolver templates, PublicMusic music) {
        this.templates = templates;
        this.music = music;
    }

    public record Tab(String key, String label, int total, String href) {}

    public record Pager(int index, int pages, String previous, String next, String updated) {}

    public record Page(
            MusicFinder.Profile profile,
            List<Tab> charts,
            String tab,
            MusicFinder.Ranking songs,
            Pager songPager,
            List<Tab> groups,
            String group,
            MusicFinder.Playlists lists,
            Pager listPager,
            MusicJournal listening) {}

    @Bean
    RouterFunction<ServerResponse> neteaseMusicPage() {
        return RouterFunctions.route().GET("/music", this::render).build();
    }

    private Mono<ServerResponse> render(ServerRequest request) {
        request.exchange().getAttributes().put(ModelConst.NO_CACHE, true);
        return music.page((view, history) -> page(
                        view,
                        request.queryParam("tab").orElse(null),
                        request.queryParam("group").orElse(null),
                        PublicEndpoint.number(request.queryParam("page").orElse("1")),
                        PublicEndpoint.number(request.queryParam("listPage").orElse("1")),
                        history == null ? null : MusicJournal.build(history, request)))
                .flatMap(page -> templates
                        .isTemplateAvailableInTheme(request.exchange(), "music")
                        .defaultIfEmpty(false)
                        .flatMap(custom -> ServerResponse.ok()
                                .contentType(MediaType.TEXT_HTML)
                                .cacheControl(CacheControl.noStore())
                                .render(
                                        custom ? "music" : TEMPLATE,
                                        Map.of(
                                                ModelConst.TEMPLATE_ID,
                                                TEMPLATE,
                                                ModelConst.NO_CACHE,
                                                true,
                                                "music",
                                                page))))
                .switchIfEmpty(ServerResponse.notFound()
                        .cacheControl(CacheControl.noStore())
                        .build());
    }

    private static String link(String tab, String group, int index, int listPage, String anchor) {
        return "/music?page=" + index + "&listPage=" + listPage + (tab == null ? "" : "&tab=" + tab)
                + (group == null ? "" : "&group=" + group) + "#" + anchor;
    }

    static Page page(PublicMusic.View view, String requestedTab, String requestedGroup, int index, int listPage) {
        return page(view, requestedTab, requestedGroup, index, listPage, null);
    }

    private static Page page(
            PublicMusic.View view,
            String requestedTab,
            String requestedGroup,
            int index,
            int listPage,
            MusicJournal journal) {
        String tab = requestedTab != null
                ? requestedTab
                : view.week() != null ? "week" : view.all() != null ? "all" : view.liked() != null ? "liked" : null;
        String group = requestedGroup != null
                ? requestedGroup
                : view.created() != null ? "created" : view.collected() != null ? "collected" : null;
        var songs = "liked".equals(tab) ? view.liked(index, TRACK_SIZE) : view.top(tab, index, TRACK_SIZE);
        var lists = view.playlists(group, listPage, LIST_SIZE);
        if ((tab != null && songs == null)
                || (group != null && lists == null)
                || index < 1
                || listPage < 1
                || (index > 1 && (songs == null || songs.tracks().isEmpty()))
                || (listPage > 1 && (lists == null || lists.items().isEmpty()))) return null;
        var charts = new ArrayList<Tab>();
        if (view.week() != null)
            charts.add(new Tab("week", "一周排行", view.week().total(), link("week", group, 1, listPage, "tracks")));
        if (view.all() != null)
            charts.add(new Tab("all", "历史排行", view.all().total(), link("all", group, 1, listPage, "tracks")));
        if (view.liked() != null)
            charts.add(new Tab("liked", "喜欢的音乐", view.liked().total(), link("liked", group, 1, listPage, "tracks")));
        var groups = new ArrayList<Tab>();
        if (view.created() != null)
            groups.add(new Tab("created", "自建", view.created().total(), link(tab, "created", index, 1, "playlists")));
        if (view.collected() != null)
            groups.add(new Tab(
                    "collected", "收藏", view.collected().total(), link(tab, "collected", index, 1, "playlists")));
        Pager songPager = null;
        if (songs != null) {
            int count = Math.max(1, Math.ceilDiv(songs.total(), TRACK_SIZE));
            songPager = new Pager(
                    index,
                    count,
                    index > 1 ? link(tab, group, index - 1, listPage, "tracks") : null,
                    index < count ? link(tab, group, index + 1, listPage, "tracks") : null,
                    DATE.format(Instant.ofEpochMilli(songs.updatedAt())));
        }
        Pager listPager = null;
        if (lists != null) {
            int count = Math.max(1, Math.ceilDiv(lists.total(), LIST_SIZE));
            listPager = new Pager(
                    listPage,
                    count,
                    listPage > 1 ? link(tab, group, index, listPage - 1, "playlists") : null,
                    listPage < count ? link(tab, group, index, listPage + 1, "playlists") : null,
                    DATE.format(Instant.ofEpochMilli(lists.updatedAt())));
        }
        return new Page(view.profile(), charts, tab, songs, songPager, groups, group, lists, listPager, journal);
    }
}
