package local.halo.neteasemusic;

import java.security.Principal;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.HandlerFunction;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;
import run.halo.app.core.extension.endpoint.CustomEndpoint;
import run.halo.app.extension.GroupVersion;

@Component
public class AccountEndpoint implements CustomEndpoint {
    private final AccountService service;
    private final SyncService sync;

    public AccountEndpoint(AccountService service, SyncService sync) {
        this.service = service;
        this.sync = sync;
    }

    @Override
    public GroupVersion groupVersion() {
        return new GroupVersion("console.netease-music.local", "v1alpha1");
    }

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        return RouterFunctions.route()
                .GET("/accounts/current", handle((owner, revision, session) -> service.status()))
                .GET("/accounts/snapshot", handle((owner, revision, session) -> sync.status()))
                .GET(
                        "/accounts/annual",
                        request -> handle((owner, revision, session) -> sync.annual(
                                        revision, request.queryParam("year").orElse(null)))
                                .handle(request))
                .POST("/accounts/footprints", handle((owner, revision, session) -> sync.footprints(revision)))
                .GET(
                        "/accounts/calendar",
                        request -> handle((owner, revision, session) -> sync.calendar(
                                        revision, request.queryParam("period").orElse(null)))
                                .handle(request))
                .GET(
                        "/accounts/trends",
                        request -> handle((owner, revision, session) -> sync.trends(
                                        revision,
                                        request.queryParam("from").orElse(null),
                                        request.queryParam("through").orElse(null),
                                        request.queryParam("compare").orElse(null)))
                                .handle(request))
                .GET(
                        "/accounts/day-tracks",
                        request -> handle((owner, revision, session) -> sync.dayTracks(
                                        revision,
                                        request.queryParam("date").orElse(null),
                                        request.queryParam("page").orElse("1"),
                                        request.queryParam("version").orElse(null)))
                                .handle(request))
                .GET(
                        "/accounts/daily",
                        request -> handle((owner, revision, session) -> sync.daily(
                                        revision, request.queryParam("month").orElse(null)))
                                .handle(request))
                .GET(
                        "/accounts/artists",
                        request -> handle((owner, revision, session) -> sync.artists(
                                        revision,
                                        request.queryParam("period").orElse("30d"),
                                        request.queryParam("month").orElse(null),
                                        request.queryParam("page").orElse("1")))
                                .handle(request))
                .GET(
                        "/accounts/history",
                        request -> handle((owner, revision, session) -> sync.history(
                                        revision, request.queryParam("page").orElse("1")))
                                .handle(request))
                .POST(
                        "/accounts/retention",
                        request -> handle((owner, revision, session) -> sync.retention(
                                        revision,
                                        request.headers().firstHeader("X-Netease-Retention"),
                                        request.headers().firstHeader("X-Netease-History-Version"),
                                        request.headers().firstHeader("X-Netease-Confirm")))
                                .handle(request))
                .POST(
                        "/accounts/backfill",
                        request -> handle((owner, revision, session) -> sync.backfill(
                                        revision, request.headers().firstHeader("X-Netease-Month")))
                                .handle(request))
                .POST("/accounts/sync", handle((owner, revision, session) -> sync.manual(revision)))
                .POST(
                        "/accounts/visibility",
                        request -> handle((owner, revision, session) -> request.bodyToMono(Visibility.class)
                                        .switchIfEmpty(Mono.error(new AccountService.Failure("settings")))
                                        .onErrorMap(ignored -> new AccountService.Failure("settings"))
                                        .flatMap(scopes -> sync.visibility(revision, scopes)))
                                .handle(request))
                .POST(
                        "/accounts/schedule",
                        request -> handle((owner, revision, session) -> sync.configure(
                                        revision,
                                        request.headers().firstHeader("X-Netease-Minutes"),
                                        request.headers().firstHeader("X-Netease-Publish-Week")))
                                .handle(request))
                .POST("/accounts/qr", handle((owner, revision, session) -> service.issue(owner, revision)))
                .POST("/accounts/poll", handle((owner, revision, session) -> service.poll(owner, session)))
                .DELETE("/accounts/qr", handle((owner, revision, session) -> service.cancel(owner, session)))
                .POST("/accounts/check", handle((owner, revision, session) -> service.check(revision)))
                .DELETE(
                        "/accounts/current",
                        request -> handle((owner, revision, session) -> service.unbind(
                                        revision,
                                        request.headers().firstHeader("X-Netease-History"),
                                        request.headers().firstHeader("X-Netease-Confirm")))
                                .handle(request))
                .build();
    }

    @FunctionalInterface
    private interface Action {
        Mono<? extends AccountService.View> apply(String owner, String revision, String session);
    }

    private HandlerFunction<ServerResponse> handle(Action action) {
        return request -> request.principal()
                .map(Principal::getName)
                .filter(name -> !name.isBlank() && !"anonymousUser".equals(name))
                .flatMap(owner -> {
                    String revision = request.headers().firstHeader("X-Netease-Revision");
                    String session = request.headers().firstHeader("X-Netease-Session");
                    if (!"console".equals(request.headers().firstHeader("X-Netease-Action"))) {
                        return error(403, "forbidden");
                    }
                    return Mono.defer(() -> action.apply(owner, revision, session))
                            .flatMap(body -> ServerResponse.ok()
                                    .cacheControl(CacheControl.noStore())
                                    .bodyValue(body));
                })
                .switchIfEmpty(error(403, "forbidden"))
                .onErrorResume(AccountService.Failure.class, failure -> {
                    String reason = failure.getMessage();
                    int status =
                            switch (reason) {
                                case "expired" -> 410;
                                case "settings" -> 400;
                                case "busy", "changed", "different" -> 409;
                                case "verification" -> 422;
                                default -> 503;
                            };
                    return error(status, reason);
                })
                .onErrorResume(ignored -> error(503, "storage"));
    }

    private static Mono<ServerResponse> error(int status, String reason) {
        return ServerResponse.status(status)
                .cacheControl(CacheControl.noStore())
                .bodyValue(Map.of("error", reason));
    }
}
