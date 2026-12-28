package local.halo.neteasemusic;

import java.util.Set;
import java.util.function.Function;
import org.springframework.http.CacheControl;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;
import run.halo.app.core.extension.endpoint.CustomEndpoint;
import run.halo.app.extension.GroupVersion;

@Component
public class PublicEndpoint implements CustomEndpoint {
    private final PublicMusic music;

    public PublicEndpoint(PublicMusic music) {
        this.music = music;
    }

    @Override
    public GroupVersion groupVersion() {
        return new GroupVersion("api.netease-music.halo.run", "v1alpha1");
    }

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        return RouterFunctions.route()
                .GET("/recent", r -> history("recent", h -> h.recent(page(r), size(r))))
                .GET("/day-tracks", r -> history("dayTracks", h -> h.dayTracks(param(r, "date"), page(r), size(r))))
                .GET("/daily", r -> history("daily", h -> h.daily(param(r, "date"))))
                .GET(
                        "/artists",
                        r -> history(
                                "artists",
                                h -> h.artists(r.queryParam("period").orElse("90d"), param(r, "month"), page(r))))
                .GET("/calendar", r -> history("calendar", h -> h.calendar(param(r, "period"), metric(r))))
                .GET("/trends", r -> history("trends", h -> h.trends(param(r, "from"), param(r, "through"), metric(r))))
                .GET("/annual", r -> history("annual", h -> h.annual(param(r, "year"))))
                .GET("/profile", request -> respond(PublicMusic.View::profile))
                .GET("/tracks/top", request -> paged(request, "top"))
                .GET("/tracks/liked", request -> paged(request, "liked"))
                .GET("/playlists", request -> paged(request, "playlists"))
                .build();
    }

    private static String param(ServerRequest request, String name) {
        return request.queryParam(name).orElse(null);
    }

    private static String metric(ServerRequest request) {
        return request.queryParam("metric").orElse("music");
    }

    private static int page(ServerRequest request) {
        return number(request.queryParam("page").orElse("1"));
    }

    private static int size(ServerRequest request) {
        return number(request.queryParam("size").orElse("20"));
    }

    private Mono<ServerResponse> history(String key, Function<PublicListening, Object> select) {
        return music.listening(PublicMusic.Output.API, key, select)
                .flatMap(result ->
                        ServerResponse.ok().cacheControl(CacheControl.noStore()).bodyValue(result))
                .switchIfEmpty(ServerResponse.notFound()
                        .cacheControl(CacheControl.noStore())
                        .build())
                .onErrorResume(
                        AccountService.Failure.class,
                        e -> ServerResponse.status("storage".equals(e.getMessage()) ? 503 : 400)
                                .cacheControl(CacheControl.noStore())
                                .build());
    }

    private Mono<ServerResponse> paged(ServerRequest request, String kind) {
        int page = number(request.queryParam("page").orElse("1"));
        int size = number(request.queryParam("size").orElse(kind.equals("top") ? "100" : "20"));
        String period = request.queryParam("period").orElse("week");
        String type = request.queryParam("type").orElse("created");
        if (!PublicMusic.validPage(page, size)
                || (kind.equals("top") && !Set.of("week", "all").contains(period))
                || (kind.equals("playlists") && !Set.of("created", "collected").contains(type))) {
            return ServerResponse.badRequest()
                    .cacheControl(CacheControl.noStore())
                    .build();
        }
        return respond(view -> switch (kind) {
            case "top" -> view.top(period, page, size);
            case "liked" -> view.liked(page, size);
            default -> view.playlists(type, page, size);
        });
    }

    static int number(String value) {
        return value.matches("[1-9][0-9]{0,4}") ? Integer.parseInt(value) : -1;
    }

    private Mono<ServerResponse> respond(Function<PublicMusic.View, Object> select) {
        return music.read(PublicMusic.Output.API)
                .mapNotNull(select)
                .flatMap(result ->
                        ServerResponse.ok().cacheControl(CacheControl.noStore()).bodyValue(result))
                .switchIfEmpty(ServerResponse.notFound()
                        .cacheControl(CacheControl.noStore())
                        .build());
    }
}
