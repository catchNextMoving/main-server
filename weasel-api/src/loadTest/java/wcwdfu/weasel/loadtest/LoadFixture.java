package wcwdfu.weasel.loadtest;

import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.data.redis.RedisSessionRepository;
import tools.jackson.databind.json.JsonMapper;

/** Internal CLI; no HTTP endpoint, component scan, migration, or application startup. */
public final class LoadFixture {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final String PREFIX = "loadtest:";
    public record Account(long userId, String subject, String sessionId, String cookie) {}
    public record Manifest(String runId, String accountTier, List<Account> accounts) {}

    public static void main(String[] args) throws Exception {
        if (args.length != 4 || !List.of("provision", "revoke", "purge-empty", "audit-search", "purge-search").contains(args[0])) {
            throw new IllegalArgumentException("Usage: provision|revoke|purge-empty|audit-search|purge-search RUN_ID COUNT MANIFEST_PATH");
        }
        String action = args[0];
        String runId = args[1];
        int count = Integer.parseInt(args[2]);
        validate(runId, count);
        if (!"YES".equals(System.getenv("LOAD_TEST_FIXTURE_ACK"))) {
            throw new IllegalArgumentException("Explicit LOAD_TEST_FIXTURE_ACK=YES is required.");
        }
        Path manifestPath = Path.of(args[3]).toAbsolutePath();
        RedisStandaloneConfiguration redis = new RedisStandaloneConfiguration(
            required("REDIS_HOST"), Integer.parseInt(env("REDIS_PORT", "6379")));
        redis.setDatabase(Integer.parseInt(env("REDIS_DATABASE", "0")));
        redis.setPassword(required("REDIS_PASSWORD"));
        var client = LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(5));
        if (Boolean.parseBoolean(env("REDIS_SSL_ENABLED", "false"))) client.useSsl();
        LettuceConnectionFactory factory = new LettuceConnectionFactory(redis, client.build());
        factory.afterPropertiesSet();
        factory.start();
        try {
            RedisTemplate<String, Object> template = new RedisTemplate<>();
            template.setConnectionFactory(factory);
            template.setKeySerializer(new StringRedisSerializer());
            template.setHashKeySerializer(new StringRedisSerializer());
            template.setValueSerializer(new JdkSerializationRedisSerializer());
            template.setHashValueSerializer(new JdkSerializationRedisSerializer());
            template.afterPropertiesSet();
            RedisSessionRepository sessions = new RedisSessionRepository(template);
            sessions.setRedisKeyNamespace(env("SESSION_REDIS_NAMESPACE", "weasel:session"));
            sessions.setDefaultMaxInactiveInterval(Duration.ofMinutes(30));
            if (action.equals("provision")) provision(runId, count, manifestPath, sessions);
            else {
                Manifest manifest = JSON.readValue(Files.readString(manifestPath), Manifest.class);
                validateManifest(manifest, runId, count);
                if (action.equals("audit-search") || action.equals("purge-search")) {
                    cleanupSearches(manifest, sessions, action.equals("purge-search"));
                } else {
                    revoke(manifest, sessions);
                    if (action.equals("purge-empty")) purgeEmpty(manifest);
                }
                System.out.println(action + " completed; accounts=" + count + "; session values omitted.");
            }
        } finally {
            factory.destroy();
        }
    }

    static void validate(String runId, int count) {
        if (!runId.matches("[a-z0-9][a-z0-9-]{7,39}")) {
            throw new IllegalArgumentException("Run ID must be 8-40 lowercase alphanumeric/hyphen characters.");
        }
        if (count < 1 || count > 64) throw new IllegalArgumentException("Account count must be 1-64.");
    }

    static void validateManifest(Manifest manifest, String runId, int count) {
        if (!runId.equals(manifest.runId()) || manifest.accounts().size() != count
            || !"FREE".equals(manifest.accountTier())) throw new IllegalArgumentException("Manifest mismatch.");
        var userIds = new java.util.HashSet<Long>();
        var sessionIds = new java.util.HashSet<String>();
        for (int i = 0; i < count; i++) {
            Account account = manifest.accounts().get(i);
            if (!account.subject().equals(PREFIX + runId + ":" + (i + 1)) || account.userId() < 1
                || !userIds.add(account.userId()) || !sessionIds.add(account.sessionId())
                || !cookie(account.sessionId()).equals(account.cookie())) {
                throw new IllegalArgumentException("Invalid or duplicate fixture identity.");
            }
            UUID.fromString(account.sessionId());
        }
    }

    static SecurityContextImpl securityContext(String subject, String email) {
        var user = new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")),
            Map.of("sub", subject, "email", email, "email_verified", true, "name", "Load test"), "sub");
        return new SecurityContextImpl(new OAuth2AuthenticationToken(user, user.getAuthorities(), "google"));
    }

    static String cookie(String sessionId) {
        return Base64.getEncoder().encodeToString(sessionId.getBytes(StandardCharsets.UTF_8));
    }

    static <S extends Session> void revoke(Manifest manifest, SessionRepository<S> sessions) {
        // Validate every existing session before deleting any: a corrupted manifest must not revoke a real user.
        for (Account account : manifest.accounts()) {
            S session = sessions.findById(account.sessionId());
            if (session == null) continue;
            SecurityContext context = session.getAttribute("SPRING_SECURITY_CONTEXT");
            if (context == null || context.getAuthentication() == null
                || !(context.getAuthentication().getPrincipal() instanceof OAuth2User principal)
                || !account.subject().equals(principal.<String>getAttribute("sub"))) {
                throw new IllegalArgumentException("Session does not belong to the expected fixture; nothing revoked.");
            }
        }
        for (Account account : manifest.accounts()) sessions.deleteById(account.sessionId());
    }

    private static Connection connection() throws Exception {
        return DriverManager.getConnection(required("DB_PROD_URL"), required("DB_PROD_USERNAME"),
            required("DB_PROD_PASSWORD"));
    }

    private static <S extends Session> void provision(String runId, int count, Path path, SessionRepository<S> sessions)
        throws Exception {
        // Fail closed on an existing file; apply owner-only permissions before any secret is written.
        Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        List<Account> accounts = new ArrayList<>();
        List<S> pendingSessions = new ArrayList<>();
        try (Connection db = connection()) {
            db.setAutoCommit(false);
            try {
                for (int i = 1; i <= count; i++) {
                    String subject = PREFIX + runId + ":" + i;
                    String email = "loadtest+" + runId + "." + i + "@example.invalid";
                    long id;
                    try (var statement = db.prepareStatement("""
                        insert into user_account (google_sub,email,email_verified,nickname,name,status,role,
                            last_login_at,created_at,updated_at)
                        values (?,?,true,?,'Load test','ACTIVE','ADMIN',now(),now(),now()) returning id
                        """)) {
                        statement.setString(1, subject);
                        statement.setString(2, email);
                        statement.setString(3, "lt" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
                        try (var result = statement.executeQuery()) { result.next(); id = result.getLong(1); }
                    }
                    try (var statement = db.prepareStatement("""
                        insert into user_credit_wallet (user_id,token_balance,version,created_at,updated_at)
                        values (?,0,0,now(),now())
                        """)) {
                        statement.setLong(1, id);
                        statement.executeUpdate();
                    }
                    var session = sessions.createSession();
                    session.setAttribute("SPRING_SECURITY_CONTEXT", securityContext(subject, email));
                    accounts.add(new Account(id, subject, session.getId(), cookie(session.getId())));
                    pendingSessions.add(session);
                }
                // Recovery manifest is durable before either store is committed.
                Files.writeString(path, JSON.writeValueAsString(new Manifest(runId, "FREE", accounts)),
                    StandardOpenOption.TRUNCATE_EXISTING);
                try (FileChannel file = FileChannel.open(path, StandardOpenOption.WRITE)) { file.force(true); }
                for (var session : pendingSessions) sessions.save(session);
                db.commit();
            } catch (Exception exception) {
                db.rollback();
                for (var session : pendingSessions) {
                    try { sessions.deleteById(session.getId()); }
                    catch (Exception cleanup) { exception.addSuppressed(cleanup); }
                }
                throw exception;
            }
        }
        System.out.println("Provisioned " + count + " synthetic ADMIN/FREE accounts; manifest is owner-only.");
    }

    private static void purgeEmpty(Manifest manifest) throws Exception {
        // Only unused fixtures. FK constraints deliberately block deleting any account with activity.
        // Used search fixtures must use the audit-search/purge-search lifecycle instead.
        try (Connection db = connection()) {
            db.setAutoCommit(false);
            try {
                assertFixtureUsers(db, manifest);
                deleteAccounts(db, manifest);
                db.commit();
            } catch (Exception exception) { db.rollback(); throw exception; }
        }
    }

    static void assertFixtureUsers(Connection db, Manifest manifest) throws Exception {
        for (Account account : manifest.accounts()) {
            try (var check = db.prepareStatement("""
                select id from user_account where id=? and google_sub=? and email=? and role='ADMIN'
                for update
                """)) {
                check.setLong(1, account.userId());
                check.setString(2, account.subject());
                check.setString(3, "loadtest+" + manifest.runId() + "."
                    + account.subject().substring(account.subject().lastIndexOf(':') + 1) + "@example.invalid");
                try (var rows = check.executeQuery()) {
                    if (!rows.next()) throw new IllegalStateException("Fixture identity mismatch; no rows deleted.");
                }
            }
        }
    }

    private static void deleteAccounts(Connection db, Manifest manifest) throws Exception {
        for (Account account : manifest.accounts()) {
            try (var wallet = db.prepareStatement("delete from user_credit_wallet where user_id=? and token_balance=0")) {
                wallet.setLong(1, account.userId());
                wallet.executeUpdate();
            }
            try (var user = db.prepareStatement("delete from user_account where id=? and google_sub=?")) {
                user.setLong(1, account.userId());
                user.setString(2, account.subject());
                if (user.executeUpdate() != 1) throw new IllegalStateException("Fixture deletion mismatch.");
            }
        }
    }

    private static <S extends Session> void cleanupSearches(Manifest manifest, SessionRepository<S> sessions, boolean purge)
        throws Exception {
        try (Connection db = connection()) {
            db.setAutoCommit(false);
            try {
                try (var statement = db.createStatement()) {
                    statement.execute("set local lock_timeout = '5s'");
                    statement.execute("set local statement_timeout = '30s'");
                }
                assertFixtureUsers(db, manifest);
                var inspected = SearchFixtureCleanup.inspect(db, manifest, Path.of(required("CHAT_ATTACHMENT_LOCAL_BASE_PATH")));
                if (purge) {
                    revoke(manifest, sessions);
                    var deleted = SearchFixtureCleanup.deleteRows(db, manifest);
                    if (!inspected.equals(deleted)) throw new IllegalStateException("Cleanup row counts changed; rolling back.");
                    deleteAccounts(db, manifest);
                    db.commit();
                } else db.rollback();
                System.out.println((purge ? "Purged " : "Ready to purge ") + JSON.writeValueAsString(inspected));
            } catch (Exception exception) { db.rollback(); throw exception; }
        }
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing environment: " + key);
        return value;
    }
    private static String env(String key, String fallback) {
        return System.getenv().getOrDefault(key, fallback);
    }
}
