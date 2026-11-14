package wcwdfu.weasel.admin.user.infra

import java.util.UUID

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.assertj.core.api.iterable.ThrowingExtractor
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import wcwdfu.weasel.admin.user.infra.AdminUserDirectoryRepository.*
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.JournalEntitlementRecord
import java.lang.reflect.RecordComponent
import java.sql.Connection
import java.sql.DriverManager
import java.time.Instant
import java.util.*

@Tag("medium")
class AdminUserDirectoryRepositoryIntegrationTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun searchesCaseInsensitivelyEscapesWildcardsAndUsesStablePages() {
        val schema = "admin_user_directory_it_" + UUID.randomUUID().toString().replace("-", "")
        val flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load()
        try {
            flyway.migrate()
            connection().use { connection ->
                connection.createStatement().use { statement ->
                    connection.setSchema(schema)
                    val empty = AdminUserDirectoryRepository(
                        JdbcTemplate(SingleConnectionDataSource(connection, true))
                    ).statistics(NOW)
                    Assertions.assertThat<StatisticsRecord?>(empty).isEqualTo(StatisticsRecord(0, 0, 0, 0))
                    statement.executeUpdate(
                        """insert into user_account (
    id, google_sub, email, email_verified, nickname, name, status, role,
    last_login_at, created_at, updated_at
) values
    (1, 'sub-1', 'first@example.com', true, 'Alpha', 'One', 'ACTIVE', 'USER', now(), now(), now()),
    (2, 'sub-2', 'second@example.com', true, 'Beta', 'ALICE Kim', 'ACTIVE', 'USER', now(), now(), now()),
    (3, 'sub-3', 'alice@example.com', true, 'Gamma', 'Three', 'ACTIVE', 'ADMIN', now(), now(), now()),
    (4, 'sub-4', 'literal@example.com', true, 'percent_%_user', 'Four', 'ACTIVE', 'USER', now(), now(), now())"""
                    )
                }
            }
            val dataSource = DriverManagerDataSource(
                schemaUrl(required("TEST_DB_URL"), schema),
                required("TEST_DB_USERNAME"),
                required("TEST_DB_PASSWORD")
            )
            val repository = AdminUserDirectoryRepository(
                JdbcTemplate(dataSource)
            )

            Assertions.assertThat(repository.count("ALICE", null, null)).isEqualTo(2)
            Assertions.assertThat<UserRecord?>(repository.findPage("ALICE", 10, 0, null, null))
                .extracting<Long?, RuntimeException?>(
                    UserRecord::id
                ).containsExactly(3L, 2L)
            Assertions.assertThat(repository.count("%_", null, null)).isOne()
            Assertions.assertThat<UserRecord?>(repository.findPage(null, 2, 0, null, null))
                .extracting<Long?, RuntimeException?>(
                    UserRecord::id
                ).containsExactly(4L, 3L)
            Assertions.assertThat<UserRecord?>(repository.findPage(null, 2, 2, null, null))
                .extracting<Long?, RuntimeException?>(
                    UserRecord::id
                ).containsExactly(2L, 1L)
            Assertions.assertThat<RecordComponent?>(UserRecord::class.java.getRecordComponents())
                .extracting<String?, RuntimeException?>(ThrowingExtractor { it: RecordComponent -> it.name })
                .containsExactly("id", "email", "nickname", "name", "role", "status", "createdAt", "lastLoginAt")
                .doesNotContain("googleSub", "contactPhoneE164", "pictureUrl")
            verifyStatisticsAndUtcTimestamps(dataSource)
            verifyPageActivityCountsAndEntitlements(JdbcTemplate(dataSource), repository)
        } finally {
            flyway.clean()
        }
    }

    @kotlin.Throws(Exception::class)
    private fun verifyStatisticsAndUtcTimestamps(dataSource: DriverManagerDataSource) {
        dataSource.getConnection().use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("set time zone 'Asia/Seoul'")
                val jdbc: JdbcTemplate = JdbcTemplate(SingleConnectionDataSource(connection, true))
                jdbc.update(
                    """update user_account set last_login_at = case id
    when 1 then timestamp '2026-09-28 03:00:00'
    when 2 then timestamp '2026-09-21 03:00:00'
    when 3 then timestamp '2026-09-21 02:59:59.999999'
    when 4 then timestamp '2026-08-29 03:00:00' end,
    created_at = case id
    when 1 then timestamp '2026-09-28 03:00:00'
    when 2 then timestamp '2026-09-21 03:00:00'
    when 3 then timestamp '2026-09-21 02:59:59.999999'
    when 4 then timestamp '2026-08-29 03:00:00' end"""
                )
                jdbc.update(
                    """insert into user_account (
    id, google_sub, email, email_verified, nickname, name, status, role,
    last_login_at, created_at, updated_at
) values
    (5, 'sub-5', 'old@example.com', true, 'Old', 'Old', 'ACTIVE', 'USER',
     timestamp '2026-08-29 02:59:59.999999', timestamp '2026-08-29 02:59:59.999999', now()),
    (6, 'sub-6', 'future@example.com', true, 'Future', 'Future', 'SUSPENDED', 'USER',
     timestamp '2026-09-28 03:00:00.000001', timestamp '2026-09-28 03:00:00.000001', now()),
    (7, 'sub-7', 'deleted@example.com', true, 'Deleted', 'Deleted', 'DELETED', 'USER',
     timestamp '2026-09-28 03:00:00', timestamp '2026-09-28 03:00:00', now())"""
                )
                val repository = AdminUserDirectoryRepository(jdbc)
                Assertions.assertThat<StatisticsRecord?>(repository.statistics(NOW))
                    .isEqualTo(StatisticsRecord(7, 3, 5, 3))
                val user: UserRecord = repository.findPage("first@example.com", 20, 0, null, null).first()
                Assertions.assertThat(user.createdAt).isEqualTo(NOW)
                Assertions.assertThat(user.lastLoginAt).isEqualTo(NOW)
                val from: Instant? = NOW.minusSeconds((7 * 24 * 3600).toLong())
                Assertions.assertThat(repository.count(null, from, NOW))
                    .isEqualTo(repository.statistics(NOW)!!.loginUserCountLast7Days)
                Assertions.assertThat<UserRecord?>(repository.findPage(null, 2, 0, from, NOW))
                    .extracting<Long?, RuntimeException?>(UserRecord::id).containsExactly(7L, 2L)
                Assertions.assertThat<UserRecord?>(repository.findPage(null, 2, 2, from, NOW))
                    .extracting<Long?, RuntimeException?>(UserRecord::id).containsExactly(1L)
                Assertions.assertThat<UserRecord?>(repository.findPage(null, 2, 4, from, NOW)).isEmpty()
                Assertions.assertThat(repository.count(null, NOW.minusSeconds((30 * 24 * 3600).toLong()), NOW))
                    .isEqualTo(repository.statistics(NOW)!!.loginUserCountLast30Days)
                Assertions.assertThat(repository.count(null, NOW, NOW)).isEqualTo(2)
                Assertions.assertThat(repository.count(null, null, NOW)).isEqualTo(6)
                Assertions.assertThat(repository.count(null, from, null)).isEqualTo(4)
                // Name/email/nickname OR conditions must not bypass the login period.
                Assertions.assertThat(repository.count("ALICE", from, NOW)).isOne()
                Assertions.assertThat<UserRecord?>(repository.findPage("ALICE", 20, 0, from, NOW))
                    .extracting<Long?, RuntimeException?>(UserRecord::id).containsExactly(2L)
                Assertions.assertThat(repository.count("%_", from, NOW)).isZero()
            }
        }
    }

    private fun verifyPageActivityCountsAndEntitlements(
        jdbc: JdbcTemplate, repository: AdminUserDirectoryRepository
    ) {
        jdbc.update(
            """insert into chat_thread (id, user_id, title, status, message_count, last_message_at, created_at, updated_at)
values (1, 1, 'fixture', 'DELETED', 1, now(), now(), now())"""
        )
        jdbc.update(
            """insert into chat_message (id, thread_id, user_id, role, content, created_at)
values (1, 1, 1, 'USER', 'fixture', now())"""
        )
        jdbc.update(
            """insert into chat_attachment
    (id, message_id, type, storage_provider, storage_key, mime_type, file_size_bytes, created_at)
values (1, 1, 'IMAGE', 'LOCAL', 'fixture.png', 'image/png', 1, now())"""
        )
        jdbc.update(
            """insert into chart_search_request (
    user_id, thread_id, user_message_id, image_attachment_id, status, stage, search_mode,
    asset_scope, instrument_type_scope, timeframe_mode, symbol_mode,
    result_limit, result_offset, created_at, updated_at
) values
    (1, 1, 1, 1, 'SUCCEEDED', 'COMPLETED', 'IMAGE_ONLY', 'ANY_ASSET_CLASS', 'ANY', 'ANY_TIMEFRAME',
     'ANY_SYMBOL', 10, 0, now(), now()),
    (1, 1, 1, 1, 'FAILED', 'FAILED', 'IMAGE_ONLY', 'ANY_ASSET_CLASS', 'ANY', 'ANY_TIMEFRAME',
     'ANY_SYMBOL', 10, 0, now(), now()),
    (1, 1, 1, 1, 'CANCELLED', 'FAILED', 'IMAGE_ONLY', 'ANY_ASSET_CLASS', 'ANY', 'ANY_TIMEFRAME',
     'ANY_SYMBOL', 10, 0, now(), now()),
    (2, 1, 1, 1, 'SUCCEEDED', 'COMPLETED', 'IMAGE_ONLY', 'ANY_ASSET_CLASS', 'ANY', 'ANY_TIMEFRAME',
     'ANY_SYMBOL', 10, 0, now(), now())"""
        )
        jdbc.update(
            """insert into community_post (
    id, category, author_id, title, content_document, content_text,
    content_schema_version, created_at, updated_at, deleted_at
) values
    (10, 'FREE', 1, 'live', '{"type":"doc"}', 'live', 1, now(), now(), null),
    (11, 'SUGGESTIONS', 1, 'live2', '{"type":"doc"}', 'live2', 1, now(), now(), null),
    (12, 'FREE', 1, 'deleted', '{"type":"doc"}', 'deleted', 1, now(), now(), now()),
    (13, 'FREE', 2, 'other', '{"type":"doc"}', 'other', 1, now(), now(), null)"""
        )
        jdbc.update(
            """insert into community_comment (
    id, post_id, parent_comment_id, author_id, depth, content, is_deleted, created_at, updated_at
) values
    (20, 10, null, 1, 0, 'live', false, now(), now()),
    (21, 10, 20, 1, 1, 'reply', false, now(), now()),
    (22, 10, null, 1, 0, null, true, now(), now()),
    (23, 12, null, 1, 0, 'deleted post comment', false, now(), now()),
    (24, 13, null, 1, 0, 'another user post', false, now(), now()),
    (25, 10, null, 2, 0, 'other author', false, now(), now())"""
        )

        val counts = repository.findActivityCounts(mutableListOf<Long>(1L, 3L))
        Assertions.assertThat<Long?, ActivityCounts?>(counts).containsEntry(1L, ActivityCounts(3, 2, 3))
        Assertions.assertThat<Long?, ActivityCounts?>(counts).doesNotContainKeys(2L, 3L)
        Assertions.assertThat<Long?, ActivityCounts?>(repository.findActivityCounts(mutableListOf<Long>(2L)))
            .containsEntry(2L, ActivityCounts(1, 1, 1))
        Assertions.assertThat<Long?, ActivityCounts?>(repository.findActivityCounts(mutableListOf<Long>())).isEmpty()
        Assertions.assertThat(repository.findPage("first@example.com", 20, 0, null, null).first().lastLoginAt)
            .isEqualTo(
                NOW
            )

        jdbc.update(
            """insert into trading_journal_entitlement (
    user_account_id, tier, valid_from, valid_until, source, updated_by_user_account_id, created_at, updated_at
) values (1, 'PAID', now(), null, 'TEST', 3, now(), now()),
         (2, 'FREE', now(), null, 'TEST', 3, now(), now())"""
        )
        val journal = TradingJournalRepository(jdbc)
        Assertions.assertThat<JournalEntitlementRecord?>(journal.findJournalEntitlements(mutableListOf<Long>(1L, 3L)))
            .singleElement().satisfies(
                ThrowingConsumer { entitlement: JournalEntitlementRecord ->
                    Assertions.assertThat(entitlement.userAccountId).isEqualTo(1L)
                    Assertions.assertThat(entitlement.tier).isEqualTo("PAID")
                    Assertions.assertThat(entitlement.validUntil).isNull()
                })
        Assertions.assertThat<JournalEntitlementRecord?>(journal.findJournalEntitlements(mutableListOf<Long>()))
            .isEmpty()
    }

    @kotlin.Throws(Exception::class)
    private fun connection(): Connection {
        return DriverManager.getConnection(
            required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
        )
    }

    private fun schemaUrl(url: String, schema: String?): String {
        return url + (if (url.contains("?")) "&" else "?") + "currentSchema=" + schema
    }

    private fun required(name: String?): String {
        val value = System.getenv(name)
        check(!(value == null || value.isBlank())) { name + " is required." }
        return value
    }

    companion object { private val NOW: Instant = Instant.parse("2026-09-28T03:00:00Z") }
}
