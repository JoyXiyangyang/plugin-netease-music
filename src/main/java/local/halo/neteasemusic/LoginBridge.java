package local.halo.neteasemusic;

import io.netty.handler.ssl.SslContextBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.netty.http.client.HttpClient;

@Component
public class LoginBridge {
    private final Mono<WebClient> client = Mono.fromCallable(LoginBridge::newClient)
            .subscribeOn(Schedulers.boundedElastic())
            .onErrorMap(e -> new AccountService.Failure("configuration"))
            .cache(value -> Duration.ofDays(1), error -> Duration.ZERO, () -> Duration.ZERO);

    private static WebClient newClient() throws Exception {
        var tls = SslContextBuilder.forClient()
                .trustManager(Path.of("/run/secrets/netease_cert").toFile())
                .build();
        return WebClient.builder()
                .baseUrl("https://netease-bridge:13002")
                .clientConnector(new ReactorClientHttpConnector(HttpClient.newConnection()
                        .secure(spec -> spec.sslContext(tls))
                        .followRedirect(false)
                        .disableRetry(true)
                        .responseTimeout(Duration.ofSeconds(46))))
                .codecs(c -> c.defaultCodecs().maxInMemorySize(1200 * 1024))
                .build();
    }

    record Reply(String phase, String key, String image, String uid, String nickname, String cookie) {
        @Override
        public String toString() {
            return "LoginBridge.Reply[redacted]";
        }
    }

    Mono<Reply> issue() {
        return post("/issue", Map.of());
    }

    Mono<Reply> poll(String key) {
        return post("/poll", Map.of("key", key));
    }

    Mono<Reply> check(String cookie) {
        return post("/check", Map.of("cookie", cookie));
    }

    static Mono<String> secret(String name) {
        return Mono.fromCallable(
                        () -> Files.readString(Path.of("/run/secrets", name)).strip())
                .subscribeOn(Schedulers.boundedElastic())
                .filter(s -> s.matches("[a-f0-9]{64}"))
                .switchIfEmpty(Mono.error(new IllegalStateException("Missing secret")))
                .onErrorMap(e -> new AccountService.Failure("configuration"));
    }

    Mono<MusicArchive.Batch> sync(String uid, String cookie, boolean settle) {
        return post(
                "/sync",
                Map.of("uid", uid, "cookie", cookie, "history", true, "settle", settle, "credits", true),
                MusicArchive.Batch.class,
                48);
    }

    record Years(String phase, String uid, java.util.List<ListeningHistory.Footprint> footprints) {
        @Override
        public String toString() {
            return "Years[redacted]";
        }
    }

    Mono<Years> footprints(String uid, String cookie) {
        return post("/footprints", Map.of("uid", uid, "cookie", cookie), Years.class, 20);
    }

    Mono<MusicArchive.Batch> backfill(String uid, String cookie, String month) {
        return post("/backfill", Map.of("uid", uid, "cookie", cookie, "month", month), MusicArchive.Batch.class, 20);
    }

    private Mono<Reply> post(String path, Map<String, String> body) {
        return post(path, body, Reply.class, 20);
    }

    private <T> Mono<T> post(String path, Map<String, ?> body, Class<T> type, int seconds) {
        return Mono.zip(client, secret("netease_token"))
                .flatMap(pair -> pair.getT1()
                        .post()
                        .uri(path)
                        .headers(headers -> headers.setBearerAuth(pair.getT2()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(body)
                        .exchangeToMono(res -> res.statusCode().value() == 200 ? res.bodyToMono(type) : Mono.empty())
                        .timeout(Duration.ofSeconds(seconds))
                        .switchIfEmpty(Mono.error(new IllegalStateException()))
                        .onErrorMap(e -> new AccountService.Failure("unavailable")));
    }
}
