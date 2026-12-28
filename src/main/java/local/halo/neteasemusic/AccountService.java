package local.halo.neteasemusic;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.Disposables;
import reactor.core.publisher.Mono;

@Component
public class AccountService implements DisposableBean {
    static final class Failure extends RuntimeException {
        Failure(String reason) {
            super(reason);
        }
    }

    public sealed interface View
            permits Account,
                    Qr,
                    SyncService.State,
                    ListeningHistory.Page,
                    ListeningStatistics.Ranking,
                    ListeningStatistics.Month,
                    ListeningYear.Report,
                    ListeningInsights.Series,
                    ListeningInsights.Details {}

    public record Account(String phase, String revision, String nickname, String uidTail, long checkedAt)
            implements View {}

    public record Qr(String phase, String session, String image, long expiresAt) implements View {
        @Override
        public String toString() {
            return "Qr[redacted]";
        }
    }

    private record Attempt(String owner, String session, String key, long expiresAt, String revision) {
        @Override
        public String toString() {
            return "Attempt[redacted]";
        }
    }

    private final AccountStore store;
    private final LoginBridge bridge;
    private final HistoryStore history;
    private final AtomicReference<Attempt> pending = new AtomicReference<>();
    private final Disposable.Swap expiry = Disposables.swap();
    private final AtomicBoolean writing = new AtomicBoolean();

    public AccountService(AccountStore store, LoginBridge bridge, HistoryStore history) {
        this.history = history;
        this.store = store;
        this.bridge = bridge;
    }

    static Account view(AccountStore.Snapshot snapshot) {
        var credential = snapshot.credential();
        if (credential == null) {
            return new Account(snapshot.locked() ? "locked" : "unbound", snapshot.revision(), "", "", 0);
        }
        String uid = credential.uid();
        return new Account(
                credential.expired() ? "invalid" : "bound",
                snapshot.revision(),
                credential.nickname(),
                uid.substring(Math.max(0, uid.length() - 4)),
                credential.checkedAt());
    }

    Mono<Account> status() {
        return store.read().map(AccountService::view);
    }

    // Serialize mutations without blocking a WebFlux worker. The Secret's version also guards
    // against a stale browser tab replacing or deleting a more recent binding.
    <T> Mono<T> mutate(Supplier<Mono<T>> operation) {
        return Mono.defer(() -> {
            if (!writing.compareAndSet(false, true)) return Mono.error(new Failure("busy"));
            // Once a write starts, finish it even when the HTTP client disconnects.
            return Mono.defer(operation).doFinally(signal -> writing.set(false)).cache();
        });
    }

    boolean authorizing() {
        var attempt = pending.get();
        return attempt != null && attempt.expiresAt() > System.currentTimeMillis();
    }

    Mono<AccountStore.Snapshot> read(String revision) {
        return store.read().map(snapshot -> {
            if (!snapshot.revision().equals(revision)) throw new Failure("changed");
            return snapshot;
        });
    }

    Mono<Qr> issue(String owner, String revision) {
        return mutate(() -> read(revision).flatMap(snapshot -> {
            if (snapshot.locked()) return Mono.error(new Failure("configuration"));
            Attempt old = pending.get();
            if (old != null
                    && old.expiresAt() > System.currentTimeMillis()
                    && !old.owner().equals(owner)) {
                return Mono.error(new Failure("busy"));
            }
            clearAttempt();
            return store.key().then(bridge.issue()).map(reply -> {
                if (!"waiting".equals(reply.phase())
                        || reply.key() == null
                        || reply.key().isBlank()
                        || reply.image() == null
                        || !reply.image().startsWith("data:image/png;base64,")) {
                    throw new Failure("unavailable");
                }
                var timeout = Duration.ofMinutes(2);
                var attempt = new Attempt(
                        owner,
                        UUID.randomUUID().toString(),
                        reply.key(),
                        System.currentTimeMillis() + timeout.toMillis(),
                        revision);
                pending.set(attempt);
                if (!expiry.update(Mono.delay(timeout).subscribe(ignored -> pending.compareAndSet(attempt, null)))) {
                    pending.compareAndSet(attempt, null);
                    throw new Failure("expired");
                }
                return new Qr("waiting", attempt.session(), reply.image(), attempt.expiresAt());
            });
        }));
    }

    private void clearAttempt() {
        pending.set(null);
        expiry.update(null);
    }

    @Override
    public void destroy() {
        expiry.dispose();
        pending.set(null);
    }

    private Attempt attempt(String owner, String session) {
        Attempt a = pending.get();
        if (a == null
                || !a.owner().equals(owner)
                || !a.session().equals(session)
                || a.expiresAt() <= System.currentTimeMillis()) throw new Failure("expired");
        return a;
    }

    Mono<Qr> cancel(String owner, String session) {
        return mutate(() -> {
            attempt(owner, session);
            clearAttempt();
            return Mono.just(new Qr("cancelled", null, null, 0));
        });
    }

    Mono<View> poll(String owner, String session) {
        return mutate(() -> {
            Attempt active = attempt(owner, session);
            return bridge.poll(active.key()).flatMap(reply -> {
                attempt(owner, session);
                if ("waiting".equals(reply.phase()) || "confirm".equals(reply.phase())) {
                    return Mono.just(new Qr(reply.phase(), session, null, active.expiresAt()));
                }
                clearAttempt();
                if ("expired".equals(reply.phase())) return Mono.error(new Failure("expired"));
                if (!verified(reply) || reply.cookie() == null || reply.cookie().isBlank()) {
                    return Mono.error(new Failure("verification"));
                }
                return read(active.revision()).flatMap(snapshot -> {
                    if (snapshot.locked()) return Mono.error(new Failure("configuration"));
                    if (snapshot.credential() != null
                            && !snapshot.credential().uid().equals(reply.uid())) {
                        return Mono.error(new Failure("different"));
                    }
                    return store.save(
                                    snapshot,
                                    new AccountStore.Credential(
                                            reply.uid(),
                                            reply.nickname(),
                                            reply.cookie(),
                                            System.currentTimeMillis(),
                                            false,
                                            snapshot.credential() == null
                                                    ? null
                                                    : snapshot.credential().archive(),
                                            UUID.randomUUID().toString()))
                            .doOnSuccess(ignored -> history.invalidate())
                            .map(AccountService::view);
                });
            });
        });
    }

    private static boolean verified(LoginBridge.Reply reply) {
        return "verified".equals(reply.phase())
                && reply.uid() != null
                && reply.uid().matches("[1-9][0-9]{0,19}");
    }

    Mono<Account> check(String revision) {
        return mutate(() -> read(revision).flatMap(snapshot -> {
            var current = snapshot.credential();
            if (current == null || current.expired()) return Mono.just(view(snapshot));
            return bridge.check(current.cookie()).flatMap(reply -> {
                if ("invalid".equals(reply.phase())
                        || "different".equals(reply.phase())
                        || (verified(reply) && !current.uid().equals(reply.uid()))) {
                    return store.save(snapshot, current.invalidate(System.currentTimeMillis()))
                            .doOnSuccess(ignored -> history.invalidate())
                            .map(AccountService::view);
                }
                if (!verified(reply)) return Mono.error(new Failure("unavailable"));
                var updated = new AccountStore.Credential(
                        current.uid(),
                        reply.nickname(),
                        current.cookie(),
                        System.currentTimeMillis(),
                        false,
                        current.archive(),
                        current.binding());
                return store.save(snapshot, updated).map(AccountService::view);
            });
        }));
    }

    Mono<Account> unbind(String revision) {
        return unbind(revision, null, null);
    }

    Mono<Account> unbind(String revision, String mode, String confirmation) {
        boolean purge = "delete".equals(mode);
        if ((mode != null && !purge && !"seal".equals(mode)) || (purge && !"delete-history".equals(confirmation))) {
            return Mono.error(new Failure("settings"));
        }
        return mutate(() -> read(revision).flatMap(snapshot -> {
            if (purge && snapshot.credential() == null) return Mono.error(new Failure("configuration"));
            clearAttempt();
            if (!purge)
                return store.remove(snapshot)
                        .doOnSuccess(ignored -> history.invalidate())
                        .thenReturn(view(AccountStore.Snapshot.EMPTY));
            // Revoke credentials first. A failed purge must not leave a live scheduler
            // repopulating the archive, and the sealed account remains available for retry.
            var account = snapshot.credential();
            return store.save(snapshot, account.invalidate(System.currentTimeMillis()))
                    .doOnSuccess(ignored -> history.invalidate())
                    .flatMap(revoked -> history.remove(account.uid()).then(Mono.defer(() -> store.remove(revoked))))
                    .thenReturn(view(AccountStore.Snapshot.EMPTY));
        }));
    }
}
