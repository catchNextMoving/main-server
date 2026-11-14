package wcwdfu.weasel.loadtest

import java.util.ArrayList
import java.util.Base64
import java.util.UUID

import org.springframework.data.redis.connection.RedisStandaloneConfiguration
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.RedisTemplate
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer
import org.springframework.data.redis.serializer.StringRedisSerializer
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContext
import org.springframework.security.core.context.SecurityContextImpl
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.session.Session
import org.springframework.session.SessionRepository
import org.springframework.session.data.redis.RedisSessionRepository
import tools.jackson.databind.json.JsonMapper
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.sql.Connection
import java.sql.DriverManager
import java.time.Duration
import java.util.*

/** Internal CLI; no HTTP endpoint, component scan, migration, or application startup.  */
object LoadFixture {
    private val JSON: JsonMapper = JsonMapper.builder().build()
    const val PREFIX: String = "loadtest:"

    @kotlin.Throws(Exception::class)
    @kotlin.jvm.JvmStatic
    fun main(args: Array<String>) {
        require(
            !(args.size != 4 || !mutableListOf<String>(
                "provision",
                "revoke",
                "purge-empty",
                "audit-search",
                "purge-search"
            ).contains(args[0]))
        ) { "Usage: provision|revoke|purge-empty|audit-search|purge-search RUN_ID COUNT MANIFEST_PATH" }
        val action = args[0]
        val runId = args[1]
        val count: Int = args[2].toInt()
        validate(runId, count)
        require("YES" == System.getenv("LOAD_TEST_FIXTURE_ACK")) { "Explicit LOAD_TEST_FIXTURE_ACK=YES is required." }
        val manifestPath = Path.of(args[3]).toAbsolutePath()
        val redis = RedisStandaloneConfiguration(
            required("REDIS_HOST"), env("REDIS_PORT", "6379")!!.toInt()
        )
        redis.setDatabase(env("REDIS_DATABASE", "0")!!.toInt())
        redis.setPassword(required("REDIS_PASSWORD"))
        val client = LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(5))
        if (env("REDIS_SSL_ENABLED", "false").toBoolean()) client.useSsl()
        val factory = LettuceConnectionFactory(redis, client.build())
        factory.afterPropertiesSet()
        factory.start()
        try {
            val template = RedisTemplate<String, Any>()
            template.setConnectionFactory(factory)
            template.setKeySerializer(StringRedisSerializer())
            template.setHashKeySerializer(StringRedisSerializer())
            template.setValueSerializer(JdkSerializationRedisSerializer())
            template.setHashValueSerializer(JdkSerializationRedisSerializer())
            template.afterPropertiesSet()
            val redisSessions = RedisSessionRepository(template)
            redisSessions.setRedisKeyNamespace(env("SESSION_REDIS_NAMESPACE", "weasel:session")!!)
            redisSessions.setDefaultMaxInactiveInterval(Duration.ofMinutes(30))
            @Suppress("UNCHECKED_CAST")
            val sessions = redisSessions as SessionRepository<Session>
            if (action == "provision") provision<Session>(
                runId,
                count,
                manifestPath,
                sessions
            )
            else {
                val manifest: Manifest = JSON.readValue<Manifest?>(Files.readString(manifestPath), Manifest::class.java)
                validateManifest(manifest, runId, count)
                if (action == "audit-search" || action == "purge-search") {
                    cleanupSearches<Session>(manifest, sessions, action == "purge-search")
                } else {
                    revoke<Session>(manifest, sessions)
                    if (action == "purge-empty") purgeEmpty(manifest)
                }
                println(action + " completed; accounts=" + count + "; session values omitted.")
            }
        } finally {
            factory.destroy()
        }
    }

    fun validate(runId: String, count: Int) {
        require(runId.matches("[a-z0-9][a-z0-9-]{7,39}".toRegex())) { "Run ID must be 8-40 lowercase alphanumeric/hyphen characters." }
        require(!(count < 1 || count > 64)) { "Account count must be 1-64." }
    }

    fun validateManifest(manifest: Manifest, runId: String, count: Int) {
        require(!((runId != manifest.runId) || manifest.accounts!!.size != count || ("FREE" != manifest.accountTier))) { "Manifest mismatch." }
        val userIds = HashSet<Long>()
        val sessionIds = HashSet<String>()
        for (i in 0..<count) {
            val account = manifest.accounts.get(i)
            require(
                !((account.subject != PREFIX + runId + ":" + (i + 1)) || account.userId < 1 || !userIds.add(account.userId) || !sessionIds.add(
                    account.sessionId!!
                ) || (LoadFixture.cookie(account.sessionId) != account.cookie))
            ) { "Invalid or duplicate fixture identity." }
            UUID.fromString(account.sessionId)
        }
    }

    fun securityContext(subject: String, email: String): SecurityContextImpl {
        val user = DefaultOAuth2User(
            java.util.List.of<SimpleGrantedAuthority>(SimpleGrantedAuthority("ROLE_USER")),
            java.util.Map.of<String, Any?>("sub", subject, "email", email, "email_verified", true, "name", "Load test"), "sub"
        )
        return SecurityContextImpl(OAuth2AuthenticationToken(user, user.getAuthorities(), "google"))
    }

    fun cookie(sessionId: String): String? {
        return Base64.getEncoder().encodeToString(sessionId.toByteArray(StandardCharsets.UTF_8))
    }

    fun <S : Session> revoke(manifest: Manifest, sessions: SessionRepository<S>) {
        // Validate every existing session before deleting any: a corrupted manifest must not revoke a real user.
        for (account in manifest.accounts!!) {
            val session = sessions.findById(account.sessionId!!)
            if (session == null) continue
            val context = session.getAttribute<SecurityContext>("SPRING_SECURITY_CONTEXT")
            val principal = context?.authentication?.principal as? OAuth2User
            require(
                !(context == null || context.getAuthentication() == null || (context.getAuthentication()!!
                    .getPrincipal() !is OAuth2User) || (account.subject != principal?.getAttribute<String>("sub")))
            ) { "Session does not belong to the expected fixture; nothing revoked." }
        }
        for (account in manifest.accounts) sessions.deleteById(account.sessionId!!)
    }

    @kotlin.Throws(Exception::class)
    private fun connection(): Connection {
        return DriverManager.getConnection(
            required("DB_PROD_URL"), required("DB_PROD_USERNAME"),
            required("DB_PROD_PASSWORD")
        )
    }

    @kotlin.Throws(Exception::class)
    private fun <S : Session> provision(runId: String, count: Int, path: Path, sessions: SessionRepository<S>) {
        // Fail closed on an existing file; apply owner-only permissions before any secret is written.
        Files.createFile(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        val accounts: MutableList<Account> = ArrayList<Account>()
        val pendingSessions: MutableList<S> = ArrayList<S>()
        connection().use { db ->
            db.setAutoCommit(false)
            try {
                for (i in 1..count) {
                    val subject = PREFIX + runId + ":" + i
                    val email = "loadtest+" + runId + "." + i + "@example.invalid"
                    val id: Long
                    db.prepareStatement(
                        """insert into user_account (google_sub,email,email_verified,nickname,name,status,role,
    last_login_at,created_at,updated_at)
values (?,?,true,?,'Load test','ACTIVE','ADMIN',now(),now(),now()) returning id"""
                    ).use { statement ->
                        statement.setString(1, subject)
                        statement.setString(2, email)
                        statement.setString(3, "lt" + UUID.randomUUID().toString().replace("-", "").substring(0, 12))
                        statement.executeQuery().use { result ->
                            result.next()
                            id = result.getLong(1)
                        }
                    }
                    db.prepareStatement(
                        """insert into user_credit_wallet (user_id,token_balance,version,created_at,updated_at)
values (?,0,0,now(),now())"""
                    ).use { statement ->
                        statement.setLong(1, id)
                        statement.executeUpdate()
                    }
                    val session = sessions.createSession()
                    session.setAttribute("SPRING_SECURITY_CONTEXT", securityContext(subject, email))
                    accounts.add(Account(id, subject, session.getId(), cookie(session.getId())))
                    pendingSessions.add(session)
                }
                // Recovery manifest is durable before either store is committed.
                Files.writeString(
                    path, JSON.writeValueAsString(Manifest(runId, "FREE", accounts)),
                    StandardOpenOption.TRUNCATE_EXISTING
                )
                FileChannel.open(path, StandardOpenOption.WRITE).use { file -> file.force(true) }
                for (session in pendingSessions) sessions.save(session)
                db.commit()
            } catch (exception: Exception) {
                db.rollback()
                for (session in pendingSessions) {
                    try { sessions.deleteById(session.getId()) } catch (cleanup: Exception) {
                        exception.addSuppressed(cleanup)
                    }
                }
                throw exception
            }
        }
        println("Provisioned " + count + " synthetic ADMIN/FREE accounts; manifest is owner-only.")
    }

    @kotlin.Throws(Exception::class)
    private fun purgeEmpty(manifest: Manifest) {
        // Only unused fixtures. FK constraints deliberately block deleting any account with activity.
        // Used search fixtures must use the audit-search/purge-search lifecycle instead.
        connection().use { db ->
            db.setAutoCommit(false)
            try {
                assertFixtureUsers(db, manifest)
                deleteAccounts(db, manifest)
                db.commit()
            } catch (exception: Exception) {
                db.rollback()
                throw exception
            }
        }
    }

    @kotlin.Throws(Exception::class)
    fun assertFixtureUsers(db: Connection, manifest: Manifest) {
        for (account in manifest.accounts!!) {
            db.prepareStatement(
                """select id from user_account where id=? and google_sub=? and email=? and role='ADMIN'
for update"""
            ).use { check ->
                check.setLong(1, account.userId)
                check.setString(2, account.subject)
                check.setString(
                    3, ("loadtest+" + manifest.runId + "."
                            + account.subject!!.substring(account.subject.lastIndexOf(':') + 1) + "@example.invalid")
                )
                check.executeQuery().use { rows ->
                    check(rows.next()) { "Fixture identity mismatch; no rows deleted." }
                }
            }
        }
    }

    @kotlin.Throws(Exception::class)
    private fun deleteAccounts(db: Connection, manifest: Manifest) {
        for (account in manifest.accounts!!) {
            db.prepareStatement("delete from user_credit_wallet where user_id=? and token_balance=0").use { wallet ->
                wallet.setLong(1, account.userId)
                wallet.executeUpdate()
            }
            db.prepareStatement("delete from user_account where id=? and google_sub=?").use { user ->
                user.setLong(1, account.userId)
                user.setString(2, account.subject)
                check(user.executeUpdate() == 1) { "Fixture deletion mismatch." }
            }
        }
    }

    @kotlin.Throws(Exception::class)
    private fun <S : Session> cleanupSearches(manifest: Manifest, sessions: SessionRepository<S>, purge: Boolean) {
        connection().use { db ->
            db.setAutoCommit(false)
            try {
                db.createStatement().use { statement ->
                    statement.execute("set local lock_timeout = '5s'")
                    statement.execute("set local statement_timeout = '30s'")
                }
                assertFixtureUsers(db, manifest)
                val inspected =
                    SearchFixtureCleanup.inspect(db, manifest, Path.of(required("CHAT_ATTACHMENT_LOCAL_BASE_PATH")))
                if (purge) {
                    revoke<S>(manifest, sessions)
                    val deleted = SearchFixtureCleanup.deleteRows(db, manifest)
                    check(inspected == deleted) { "Cleanup row counts changed; rolling back." }
                    deleteAccounts(db, manifest)
                    db.commit()
                } else db.rollback()
                println((if (purge) "Purged " else "Ready to purge ") + JSON.writeValueAsString(inspected))
            } catch (exception: Exception) {
                db.rollback()
                throw exception
            }
        }
    }

    private fun required(key: String?): String {
        val value = System.getenv(key)
        require(!(value == null || value.isBlank())) { "Missing environment: " + key }
        return value
    }

    private fun env(key: String?, fallback: String?): String? { return System.getenv().getOrDefault(key, fallback) }

    @kotlin.jvm.JvmRecord
    data class Account(val userId: Long, val subject: String?, val sessionId: String?, val cookie: String?)

    @kotlin.jvm.JvmRecord
    data class Manifest(val runId: String?, val accountTier: String?, val accounts: MutableList<Account>?)
}
