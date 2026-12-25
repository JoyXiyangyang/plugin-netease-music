package local.halo.neteasemusic;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import run.halo.app.extension.Metadata;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.app.extension.Secret;
import tools.jackson.databind.json.JsonMapper;

@Component
public class AccountStore {
    static final String NAME = "plugin-netease-music-account";
    private static final String FIELD = "account-v1";
    private static final byte[] CONTEXT = (NAME + "/" + FIELD).getBytes(StandardCharsets.UTF_8);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ReactiveExtensionClient client;

    public AccountStore(ReactiveExtensionClient client) {
        this.client = client;
    }

    record Credential(
            String uid,
            String nickname,
            String cookie,
            long checkedAt,
            boolean expired,
            MusicArchive archive,
            String binding) {
        // M1 records have no archive. Expired credentials must never restore a prior snapshot.
        Credential {
            if (binding == null) binding = "legacy";
            if (archive == null || expired) archive = MusicArchive.empty();
        }

        Credential(String uid, String nickname, String cookie, long checkedAt, boolean expired) {
            this(uid, nickname, cookie, checkedAt, expired, MusicArchive.empty());
        }

        Credential(String uid, String nickname, String cookie, long checkedAt, boolean expired, MusicArchive archive) {
            this(uid, nickname, cookie, checkedAt, expired, archive, "legacy");
        }

        Credential withArchive(MusicArchive data) {
            return new Credential(uid, nickname, cookie, checkedAt, expired, data, binding);
        }

        Credential invalidate(long now) {
            return new Credential(uid, nickname, "", now, true, null, binding);
        }

        @Override
        public String toString() {
            return "Credential[redacted]";
        }
    }

    record Snapshot(Secret secret, Credential credential) {
        static final Snapshot EMPTY = new Snapshot(null, null);

        String revision() {
            if (secret == null) return "none";
            var meta = secret.getMetadata();
            // Secret versions may start over after a delete and rebind. Reject stale
            // tabs even when the newly created account has the same version number.
            var created = meta.getCreationTimestamp();
            return (created == null ? "" : created.toEpochMilli() + "-") + meta.getVersion();
        }

        boolean locked() {
            return secret != null && credential == null;
        }

        @Override
        public String toString() {
            return "Snapshot[redacted]";
        }
    }

    Mono<String> key() {
        return LoginBridge.secret("netease_storage");
    }

    Mono<Snapshot> read() {
        return client.fetch(Secret.class, NAME)
                .filter(secret -> secret.getMetadata().getDeletionTimestamp() == null)
                .flatMap(secret -> {
                    String value = secret.getStringData() == null
                            ? null
                            : secret.getStringData().get(FIELD);
                    if (value == null
                            && secret.getData() != null
                            && secret.getData().get(FIELD) != null) {
                        value = new String(secret.getData().get(FIELD), StandardCharsets.UTF_8);
                    }
                    if (value == null) return Mono.error(new AccountService.Failure("storage"));
                    String encrypted = value;
                    return key().map(key -> new Snapshot(secret, decrypt(encrypted, key)))
                            .onErrorReturn(new Snapshot(secret, null));
                })
                .defaultIfEmpty(Snapshot.EMPTY);
    }

    Mono<Snapshot> save(Snapshot previous, Credential account) {
        return key().flatMap(key -> {
            Secret secret = previous.secret();
            if (secret == null) {
                secret = new Secret();
                secret.setMetadata(new Metadata());
                secret.getMetadata().setName(NAME);
                secret.setType(Secret.SECRET_TYPE_OPAQUE);
            }
            String encrypted = encrypt(account, key);
            if (encrypted.length() > 960000) return Mono.error(new AccountService.Failure("limit"));
            secret.setData(null);
            secret.setStringData(Map.of(FIELD, encrypted));
            return (previous.secret() == null ? client.create(secret) : client.update(secret))
                    .map(saved -> new Snapshot(saved, account));
        });
    }

    Mono<Void> remove(Snapshot previous) {
        return previous.secret() == null
                ? Mono.empty()
                : client.delete(previous.secret()).then();
    }

    // Only the encrypted envelope goes into Halo. A new 96-bit nonce is used on every write.
    private static Cipher cipher(int mode, String key, byte[] nonce, byte[] context) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(HexFormat.of().parseHex(key), "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(context);
        return cipher;
    }

    static String encrypt(Credential account, String key) {
        return Base64.getEncoder().encodeToString(seal(JSON.writeValueAsBytes(account), key, CONTEXT));
    }

    static byte[] seal(byte[] plain, String key, byte[] context) {
        try {
            byte[] nonce = new byte[12];
            RANDOM.nextBytes(nonce);
            byte[] data = cipher(Cipher.ENCRYPT_MODE, key, nonce, context).doFinal(plain);
            return ByteBuffer.allocate(nonce.length + data.length)
                    .put(nonce)
                    .put(data)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new AccountService.Failure("storage");
        }
    }

    static Credential decrypt(String value, String key) {
        try {
            return JSON.readValue(open(Base64.getDecoder().decode(value), key, CONTEXT), Credential.class);
        } catch (RuntimeException e) {
            throw new AccountService.Failure("storage");
        }
    }

    static byte[] open(byte[] envelope, String key, byte[] context) {
        try {
            ByteBuffer buffer = ByteBuffer.wrap(envelope);
            byte[] nonce = new byte[12];
            buffer.get(nonce);
            return cipher(Cipher.DECRYPT_MODE, key, nonce, context)
                    .doFinal(buffer.array(), buffer.position(), buffer.remaining());
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new AccountService.Failure("storage");
        }
    }
}
