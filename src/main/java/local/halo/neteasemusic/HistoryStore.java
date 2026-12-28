package local.halo.neteasemusic;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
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
    private final Clock clock;
    private final long budget;
    private final Object loading = new Object();
    private final Object publication = new Object();
    private volatile Object generation = new Object();
    private volatile Snapshot cached;

    // The HMAC-derived path partitions accounts and keys without retaining a key.
    private record Version(
            Path path,
            String binding,
            LocalDate day,
            Object generation,
            Object identity,
            FileTime created,
            FileTime modified,
            long size) {}

    private record Snapshot(Version version, ListeningHistory history, ListeningIndex index) {
        ListeningStatistics query() {
            return new ListeningStatistics(history, version.day(), index);
        }
    }

    @Autowired
    public HistoryStore(AccountStore accounts, Environment env) {
        this(
                accounts,
                Path.of(env.getProperty("halo.work-dir", System.getProperty("user.home") + "/.halo2"))
                        .resolve("plugin-data/plugin-netease-music/history-v1"));
    }

    HistoryStore(AccountStore accounts, Path root) {
        this(
                accounts,
                root,
                Clock.system(ListeningHistory.ZONE),
                Math.min(128L << 20, Runtime.getRuntime().maxMemory() / 5));
    }

    HistoryStore(AccountStore accounts, Path root, Clock clock, long budget) {
        this.accounts = accounts;
        this.root = root;
        this.clock = clock.withZone(ListeningHistory.ZONE);
        this.budget = budget;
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

    // Estimate retained size from expanded JSON, including variable-length metadata.
    // Count while parsing so that no second plaintext buffer is needed.
    private static final class HistoryInput extends GZIPInputStream {
        long bytes;

        HistoryInput(byte[] compressed) throws IOException {
            super(new ByteArrayInputStream(compressed));
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int count = super.read(b, off, len);
            if (count > 0) bytes += count;
            return count;
        }
    }

    private record Decoded(ListeningHistory history, long weight) {}

    private Decoded decode(Path file, String key) throws IOException {
        if (Files.notExists(file)) return new Decoded(new ListeningHistory(), 0);
        byte[] compressed = AccountStore.open(Files.readAllBytes(file), key, context(file));
        try (var in = new HistoryInput(compressed)) {
            var history = JSON.readValue(in, ListeningHistory.class);
            if (history == null) throw new IOException();
            return new Decoded(history, 65536 + 5 * in.bytes);
        }
    }

    private ListeningHistory read(Path file, String key) throws IOException {
        return decode(file, key).history();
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
            invalidate();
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

    void invalidate() {
        synchronized (publication) {
            generation = new Object();
            cached = null;
        }
    }

    record Epoch(Object generation, LocalDate day) {}

    Epoch epoch() {
        return new Epoch(generation, LocalDate.now(clock));
    }

    private Version version(Path file, String binding) throws IOException {
        var token = generation;
        var today = LocalDate.now(clock);
        try {
            var a = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!a.isRegularFile() || !Files.isReadable(file)) throw new IOException();
            return new Version(
                    file, binding, today, token, a.fileKey(), a.creationTime(), a.lastModifiedTime(), a.size());
        } catch (NoSuchFileException absent) {
            return new Version(file, binding, today, token, null, null, null, -1);
        }
    }

    private void check(Version v) throws IOException {
        if (!v.equals(version(v.path(), v.binding()))) throw new AccountService.Failure("changed");
    }

    // Only cold readers wait for one another. Writes use a separate monitor and
    // atomically replace files, so a slow query cannot stall synchronization.
    private <T> T select(Path path, String binding, String key, Function<ListeningStatistics, T> query)
            throws IOException {
        var current = version(path, binding);
        var snapshot = cached;
        if (snapshot == null || !current.equals(snapshot.version())) {
            synchronized (loading) {
                check(current);
                snapshot = cached;
                if (snapshot == null || !current.equals(snapshot.version())) {
                    cached = null;
                    var decoded = decode(path, key);
                    var index = ListeningIndex.prepare(decoded.history(), current.day());
                    snapshot = new Snapshot(current, decoded.history(), index);
                    check(current);
                    // Bound transient copies as well: do not start the next oversized
                    // load until this request has finished using its private copy.
                    if (decoded.weight() > budget) {
                        T result = query.apply(snapshot.query());
                        check(current);
                        return result;
                    }
                    synchronized (publication) {
                        if (generation != current.generation()) throw new AccountService.Failure("changed");
                        cached = snapshot;
                    }
                }
            }
        }
        T result = query.apply(snapshot.query());
        check(current);
        return result;
    }

    <T> Mono<T> statistics(String uid, String binding, Function<ListeningStatistics, T> query) {
        return accounts.key()
                .switchIfEmpty(Mono.error(new AccountService.Failure("storage")))
                .flatMap(key -> Mono.fromCallable(() -> select(file(uid, key), binding, key, query))
                        .subscribeOn(Schedulers.boundedElastic()))
                .doOnError(e -> {
                    if (!(e instanceof AccountService.Failure)
                            || "storage".equals(e.getMessage())
                            || "configuration".equals(e.getMessage())) invalidate();
                })
                .onErrorMap(e -> !(e instanceof AccountService.Failure), e -> new AccountService.Failure("storage"));
    }

    Mono<ListeningHistory.Page> page(String uid, int number) {
        return statistics(uid, "legacy", stats -> stats.page(number));
    }

    Mono<ListeningHistory.Page> update(String uid, Consumer<ListeningHistory> edit) {
        return io(key -> {
            var file = file(uid, key);
            var h = read(file, key);
            var today = LocalDate.now(clock);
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
                    var deleted = Files.deleteIfExists(target);
                    invalidate();
                    return deleted;
                })
                .then();
    }

    Mono<Void> maintain(LocalDate today) {
        return io(key -> {
                    var existing = cached;
                    if (existing != null && !today.equals(existing.version().day())) invalidate();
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
