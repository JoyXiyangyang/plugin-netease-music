package local.halo.neteasemusic;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class SyncService {
    private static final Logger log = LoggerFactory.getLogger(SyncService.class);

    public record State(AccountService.Account account, MusicArchive archive, long nextRun, boolean syncing)
            implements AccountService.View {}

    private final AccountStore store;
    private final AccountService accounts;
    private final LoginBridge bridge;
    private final HistoryStore history;
    private final AtomicBoolean syncing = new AtomicBoolean();

    public SyncService(AccountStore store, AccountService accounts, LoginBridge bridge, HistoryStore history) {
        this.history = history;
        this.store = store;
        this.accounts = accounts;
        this.bridge = bridge;
    }

    private State state(AccountStore.Snapshot snapshot, boolean active) {
        var credential = snapshot.credential();
        var archive = credential == null || credential.expired() ? null : credential.archive();
        return new State(AccountService.view(snapshot), archive, archive == null ? 0 : archive.nextRun(), active);
    }

    Mono<State> status() {
        return store.read().map(snapshot -> state(snapshot, syncing.get()));
    }

    private Mono<AccountStore.Snapshot> bound(String revision) {
        if (accounts.authorizing()) return Mono.error(new AccountService.Failure("busy"));
        return accounts.read(revision)
                .filter(s -> s.credential() != null && !s.credential().expired())
                .switchIfEmpty(Mono.error(new AccountService.Failure("changed")));
    }

    Mono<State> configure(String revision, String minutes, String visibility) {
        if (minutes == null
                || !minutes.matches("[0-9]{1,4}")
                || (visibility != null && !"true".equals(visibility) && !"false".equals(visibility))) {
            return Mono.error(new AccountService.Failure("settings"));
        }
        return accounts.mutate(() -> bound(revision).flatMap(snapshot -> {
            var account = snapshot.credential();
            var scopes = account.archive().visibility();
            if (visibility != null) {
                // Old consoles could only set weekly access to the two original outputs.
                if (!scopes.equals(Visibility.legacy(false)) && !scopes.equals(Visibility.legacy(true))) {
                    return Mono.error(new AccountService.Failure("changed"));
                }
                scopes = Visibility.legacy(Boolean.parseBoolean(visibility));
            }
            var archive = account.archive().settings(Integer.parseInt(minutes), scopes);
            return store.save(snapshot, account.withArchive(archive))
                    .doOnSuccess(ignored -> history.invalidate())
                    .map(saved -> state(saved, false));
        }));
    }

    Mono<State> visibility(String revision, Visibility scopes) {
        return accounts.mutate(() -> bound(revision).flatMap(snapshot -> {
            var account = snapshot.credential();
            var archive = account.archive().settings(account.archive().minutes(), scopes);
            return store.save(snapshot, account.withArchive(archive))
                    .doOnSuccess(ignored -> history.invalidate())
                    .map(saved -> state(saved, false));
        }));
    }

    Mono<State> manual(String revision) {
        return accounts.mutate(() -> bound(revision).flatMap(s -> collect(s, "manual")));
    }

    // The publisher is assembled once by Spring. Re-read persistent state on each subscription.
    @Scheduled(initialDelay = 10000, fixedDelay = 15000)
    public Mono<Void> scheduled() {
        return Mono.defer(() -> accounts.mutate(() -> {
                    if (accounts.authorizing()) return Mono.empty();
                    return store.read()
                            .filter(s -> s.credential() != null
                                    && !s.credential().expired()
                                    && s.credential().archive().due(System.currentTimeMillis()))
                            .flatMap(s -> collect(s, "auto"));
                }))
                .then()
                .onErrorResume(e -> {
                    if (!(e instanceof AccountService.Failure failure && "busy".equals(failure.getMessage()))) {
                        log.warn("网易云音乐自动同步未完成，请检查账号和本地存储");
                    }
                    return Mono.empty();
                });
    }

    @Scheduled(initialDelay = 30000, fixedDelay = 3600000)
    public Mono<Void> maintainHistory() {
        return Mono.defer(() -> history.maintain(LocalDate.now(ListeningHistory.ZONE)))
                .onErrorResume(e -> {
                    log.warn("网易云历史清理未完成，请检查历史目录与密钥");
                    return Mono.empty();
                });
    }

    private <T> Mono<T> statistics(
            String revision, java.util.function.BiFunction<ListeningStatistics, MusicArchive, T> query) {
        return bound(revision)
                .flatMap(s -> history.statistics(
                        s.credential().uid(),
                        s.credential().binding(),
                        stats -> query.apply(stats, s.credential().archive())))
                .flatMap(result -> bound(revision).thenReturn(result));
    }

    Mono<ListeningYear.Report> annual(String revision, String year) {
        return statistics(revision, (stats, archive) -> stats.annual(year));
    }

    // Never fetch footprints as a side effect of reading a report or changing years.
    Mono<AccountService.Account> footprints(String revision) {
        return accounts.mutate(() -> bound(revision).flatMap(s -> {
            var account = s.credential();
            return bridge.footprints(account.uid(), account.cookie()).flatMap(reply -> {
                long now = System.currentTimeMillis();
                if ("invalid".equals(reply.phase())
                        || "different".equals(reply.phase())
                        || ("verified".equals(reply.phase()) && !account.uid().equals(reply.uid()))) {
                    return store.save(s, account.invalidate(now))
                            .doOnSuccess(ignored -> history.invalidate())
                            .then(Mono.error(new AccountService.Failure("changed")));
                }
                if (!"verified".equals(reply.phase())) return Mono.error(new AccountService.Failure("unavailable"));
                return history.update(account.uid(), h -> h.replaceFootprints(reply.footprints(), now))
                        .thenReturn(AccountService.view(s));
            });
        }));
    }

    Mono<ListeningInsights.Series> calendar(String revision, String period) {
        return statistics(revision, (stats, archive) -> stats.insights().calendar(period));
    }

    Mono<ListeningInsights.Series> trends(String revision, String from, String through, String compare) {
        return statistics(revision, (stats, archive) -> stats.insights().trends(from, through, compare));
    }

    Mono<ListeningInsights.Details> dayTracks(String revision, String date, String page, String version) {
        return statistics(revision, (stats, archive) -> stats.insights().details(date, page, version));
    }

    Mono<ListeningStatistics.Month> daily(String revision, String month) {
        return statistics(revision, (stats, archive) -> stats.daily(month));
    }

    Mono<ListeningStatistics.Ranking> artists(String revision, String period, String month, String page) {
        return statistics(revision, (stats, archive) -> stats.artists(period, month, page, archive));
    }

    Mono<ListeningHistory.Page> history(String revision, String page) {
        if (page == null || !page.matches("[1-9][0-9]{0,7}")) return Mono.error(new AccountService.Failure("settings"));
        return bound(revision)
                .flatMap(s -> history.statistics(
                        s.credential().uid(), s.credential().binding(), stats -> stats.page(Integer.parseInt(page))))
                .flatMap(result -> bound(revision).thenReturn(result));
    }

    Mono<ListeningHistory.Page> retention(String revision, String days, String version, String confirmed) {
        if (days == null || !days.matches("0|30|90|180|365") || version == null || !version.matches("[0-9]{1,17}"))
            return Mono.error(new AccountService.Failure("settings"));
        return accounts.mutate(() -> bound(revision)
                .flatMap(s -> history.update(
                        s.credential().uid(),
                        h -> h.configure(
                                Integer.parseInt(days),
                                Long.parseLong(version),
                                "shorten".equals(confirmed),
                                LocalDate.now(ListeningHistory.ZONE)))));
    }

    private boolean invalid(MusicArchive.Batch batch, AccountStore.Credential account) {
        return "invalid".equals(batch.phase())
                || "different".equals(batch.phase())
                || ("verified".equals(batch.phase()) && !account.uid().equals(batch.uid()));
    }

    private Mono<MusicArchive.Batch> safe(Mono<MusicArchive.Batch> call) {
        return call.onErrorResume(e -> Mono.just(MusicArchive.Batch.failure(
                        e instanceof AccountService.Failure && "configuration".equals(e.getMessage())
                                ? "configuration"
                                : "unavailable")))
                .map(batch -> "verified".equals(batch.phase())
                                || "invalid".equals(batch.phase())
                                || "different".equals(batch.phase())
                        ? batch
                        : MusicArchive.Batch.failure(
                                "configuration".equals(batch.error("*")) ? "configuration" : "unavailable"));
    }

    Mono<ListeningHistory.Page> backfill(String revision, String month) {
        var target = ListeningHistory.month(month, System.currentTimeMillis());
        return accounts.mutate(() -> bound(revision).flatMap(s -> {
            var account = s.credential();
            return safe(bridge.backfill(account.uid(), account.cookie(), month)).flatMap(batch -> {
                long now = System.currentTimeMillis();
                if (invalid(batch, account)) {
                    return store.save(s, account.invalidate(now))
                            .doOnSuccess(ignored -> history.invalidate())
                            .then(Mono.error(new AccountService.Failure("changed")));
                }
                return history.update(
                        account.uid(),
                        h -> h.mergeReport(target, batch.month(), batch.error("month"), account.binding(), now));
            });
        }));
    }

    private Mono<State> collect(AccountStore.Snapshot snapshot, String source) {
        var account = snapshot.credential();
        syncing.set(true);
        boolean settle =
                !ListeningHistory.date(account.archive().lastAttempt()).equals(LocalDate.now(ListeningHistory.ZONE));
        return safe(Mono.defer(() -> bridge.sync(account.uid(), account.cookie(), settle)))
                .flatMap(batch -> {
                    long now = System.currentTimeMillis();
                    if (invalid(batch, account)) {
                        return store.save(snapshot, account.invalidate(now))
                                .doOnSuccess(ignored -> history.invalidate());
                    }
                    var archive = account.archive().merge(batch, now, source);
                    return store.save(snapshot, account.withArchive(archive))
                            .flatMap(saved -> history.update(
                                            account.uid(), h -> h.collect(batch, account.binding(), now, settle))
                                    .thenReturn(saved));
                })
                .map(saved -> state(saved, false))
                .doFinally(ignored -> syncing.set(false));
    }
}
