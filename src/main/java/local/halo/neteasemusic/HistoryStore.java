package local.halo.neteasemusic;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.json.JsonMapper;

@Component
public class HistoryStore {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final AccountStore accounts;
    private final Path root;

    @Autowired
    public HistoryStore(AccountStore accounts, Environment env) {
        this(
                accounts,
                Path.of(env.getProperty("halo.work-dir", System.getProperty("user.home") + "/.halo2"))
                        .resolve("plugin-data/plugin-netease-music/history-v1"));
    }

    HistoryStore(AccountStore accounts, Path root) {
        this.accounts = accounts;
        this.root = root;
    }

    private Path file(String uid, String key) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(HexFormat.of().parseHex(key), "HmacSHA256"));
        var tag = mac.doFinal(("netease/history/v1/" + uid).getBytes(StandardCharsets.UTF_8));
        return root.resolve(HexFormat.of().formatHex(tag) + ".bin");
    }

    private static byte[] context(Path file) {
        return ("netease/history/v1/" + file.getFileName()).getBytes(StandardCharsets.UTF_8);
    }

    private ListeningHistory read(Path file, String key) throws IOException {
        if (Files.notExists(file)) return new ListeningHistory();
        byte[] compressed = AccountStore.open(Files.readAllBytes(file), key, context(file));
        try (var in = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            return JSON.readValue(in, ListeningHistory.class);
        }
    }

    private void save(Path file, String key, ListeningHistory history) throws IOException {
        history.version++;
        var bytes = new ByteArrayOutputStream();
        try (var zip = new GZIPOutputStream(bytes)) {
            JSON.writeValue(zip, history);
        }
        var encrypted = AccountStore.seal(bytes.toByteArray(), key, context(file));
        Files.createDirectories(root);
        var tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.write(tmp, encrypted);
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    @FunctionalInterface
    private interface Operation<T> {
        T run(String key) throws Exception;
    }

    // A single Halo instance owns this volume. Also serialize maintenance with logout
    // and cancelled WebFlux requests that may still be completing their disk writes.
    private synchronized <T> T locked(Operation<T> action, String key) throws Exception {
        return action.run(key);
    }

    private <T> Mono<T> io(Operation<T> action) {
        return accounts.key()
                .flatMap(key -> Mono.fromCallable(() -> locked(action, key)).subscribeOn(Schedulers.boundedElastic()))
                .onErrorMap(e -> !(e instanceof AccountService.Failure), e -> new AccountService.Failure("storage"));
    }

    <T> Mono<T> statistics(String uid, Function<ListeningStatistics, T> query) {
        return io(key ->
                query.apply(new ListeningStatistics(read(file(uid, key), key), LocalDate.now(ListeningHistory.ZONE))));
    }

    Mono<ListeningHistory.Page> page(String uid, int number) {
        return io(key -> read(file(uid, key), key).page(number, LocalDate.now(ListeningHistory.ZONE)));
    }

    Mono<ListeningHistory.Page> update(String uid, Consumer<ListeningHistory> edit) {
        return io(key -> {
            var file = file(uid, key);
            var h = read(file, key);
            var today = LocalDate.now(ListeningHistory.ZONE);
            h.prune(today);
            edit.accept(h);
            save(file, key, h);
            return h.page(1, today);
        });
    }

    Mono<Void> remove(String uid) {
        return io(key -> {
                    var target = file(uid, key);
                    Files.deleteIfExists(target.resolveSibling(target.getFileName() + ".tmp"));
                    return Files.deleteIfExists(target);
                })
                .then();
    }

    Mono<Void> maintain(LocalDate today) {
        return io(key -> {
                    if (Files.notExists(root)) return true;
                    boolean failed = false;
                    try (var files = Files.list(root)) {
                        for (var file : files.toList()) {
                            if (!file.getFileName().toString().matches("[0-9a-f]{64}\\.bin")) continue;
                            try {
                                var history = read(file, key);
                                if (history.prune(today)) save(file, key, history);
                            } catch (Exception e) {
                                // A damaged or separately keyed archive cannot suppress cleanup of others.
                                failed = true;
                            }
                        }
                    }
                    if (failed) throw new AccountService.Failure("storage");
                    return true;
                })
                .then();
    }
}
