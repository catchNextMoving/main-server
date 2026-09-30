package wcwdfu.weasel.admin.user.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;

@Tag("medium")
class AdminUserDirectoryRepositoryIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-09-28T03:00:00Z");

    @Test
    void searchesCaseInsensitivelyEscapesWildcardsAndUsesStablePages() throws Exception {
        String schema = "admin_user_directory_it_" + UUID.randomUUID().toString().replace("-", "");
        Flyway flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load();
        try {
            flyway.migrate();
            try (Connection connection = connection(); Statement statement = connection.createStatement()) {
                connection.setSchema(schema);
                var empty = new AdminUserDirectoryRepository(
                    new JdbcTemplate(new SingleConnectionDataSource(connection, true))
                ).statistics(NOW);
                assertThat(empty).isEqualTo(new AdminUserDirectoryRepository.StatisticsRecord(0, 0, 0, 0));
                statement.executeUpdate("""
                    insert into user_account (
                        id, google_sub, email, email_verified, nickname, name, status, role,
                        last_login_at, created_at, updated_at
                    ) values
                        (1, 'sub-1', 'first@example.com', true, 'Alpha', 'One', 'ACTIVE', 'USER', now(), now(), now()),
                        (2, 'sub-2', 'second@example.com', true, 'Beta', 'ALICE Kim', 'ACTIVE', 'USER', now(), now(), now()),
                        (3, 'sub-3', 'alice@example.com', true, 'Gamma', 'Three', 'ACTIVE', 'ADMIN', now(), now(), now()),
                        (4, 'sub-4', 'literal@example.com', true, 'percent_%_user', 'Four', 'ACTIVE', 'USER', now(), now(), now())
                    """);
            }
            DriverManagerDataSource dataSource = new DriverManagerDataSource(
                schemaUrl(required("TEST_DB_URL"), schema),
                required("TEST_DB_USERNAME"),
                required("TEST_DB_PASSWORD")
            );
            AdminUserDirectoryRepository repository = new AdminUserDirectoryRepository(
                new JdbcTemplate(dataSource)
            );

            assertThat(repository.count("ALICE", null, null)).isEqualTo(2);
            assertThat(repository.findPage("ALICE", 10, 0, null, null)).extracting(
                AdminUserDirectoryRepository.UserRecord::id
            ).containsExactly(3L, 2L);
            assertThat(repository.count("%_", null, null)).isOne();
            assertThat(repository.findPage(null, 2, 0, null, null)).extracting(
                AdminUserDirectoryRepository.UserRecord::id
            ).containsExactly(4L, 3L);
            assertThat(repository.findPage(null, 2, 2, null, null)).extracting(
                AdminUserDirectoryRepository.UserRecord::id
            ).containsExactly(2L, 1L);
            assertThat(AdminUserDirectoryRepository.UserRecord.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName)
                .containsExactly("id", "email", "nickname", "name", "role", "status", "createdAt", "lastLoginAt")
                .doesNotContain("googleSub", "contactPhoneE164", "pictureUrl");
            verifyStatisticsAndUtcTimestamps(dataSource);
            verifyPageActivityCountsAndEntitlements(new JdbcTemplate(dataSource), repository);
        } finally {
            flyway.clean();
        }
    }

    private void verifyStatisticsAndUtcTimestamps(DriverManagerDataSource dataSource) throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("set time zone 'Asia/Seoul'");
            JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.update("""
                update user_account set last_login_at = case id
                    when 1 then timestamp '2026-09-28 03:00:00'
                    when 2 then timestamp '2026-09-21 03:00:00'
                    when 3 then timestamp '2026-09-21 02:59:59.999999'
                    when 4 then timestamp '2026-08-29 03:00:00' end,
                    created_at = case id
                    when 1 then timestamp '2026-09-28 03:00:00'
                    when 2 then timestamp '2026-09-21 03:00:00'
                    when 3 then timestamp '2026-09-21 02:59:59.999999'
                    when 4 then timestamp '2026-08-29 03:00:00' end
                """);
            jdbc.update("""
                insert into user_account (
                    id, google_sub, email, email_verified, nickname, name, status, role,
                    last_login_at, created_at, updated_at
                ) values
                    (5, 'sub-5', 'old@example.com', true, 'Old', 'Old', 'ACTIVE', 'USER',
                     timestamp '2026-08-29 02:59:59.999999', timestamp '2026-08-29 02:59:59.999999', now()),
                    (6, 'sub-6', 'future@example.com', true, 'Future', 'Future', 'SUSPENDED', 'USER',
                     timestamp '2026-09-28 03:00:00.000001', timestamp '2026-09-28 03:00:00.000001', now()),
                    (7, 'sub-7', 'deleted@example.com', true, 'Deleted', 'Deleted', 'DELETED', 'USER',
                     timestamp '2026-09-28 03:00:00', timestamp '2026-09-28 03:00:00', now())
                """);
            var repository = new AdminUserDirectoryRepository(jdbc);
            assertThat(repository.statistics(NOW))
                .isEqualTo(new AdminUserDirectoryRepository.StatisticsRecord(7, 3, 5, 3));
            var user = repository.findPage("first@example.com", 20, 0, null, null).getFirst();
            assertThat(user.createdAt()).isEqualTo(NOW);
            assertThat(user.lastLoginAt()).isEqualTo(NOW);
            Instant from = NOW.minusSeconds(7 * 24 * 3600);
            assertThat(repository.count(null, from, NOW)).isEqualTo(repository.statistics(NOW).loginUserCountLast7Days());
            assertThat(repository.findPage(null, 2, 0, from, NOW))
                .extracting(AdminUserDirectoryRepository.UserRecord::id).containsExactly(7L, 2L);
            assertThat(repository.findPage(null, 2, 2, from, NOW))
                .extracting(AdminUserDirectoryRepository.UserRecord::id).containsExactly(1L);
            assertThat(repository.findPage(null, 2, 4, from, NOW)).isEmpty();
            assertThat(repository.count(null, NOW.minusSeconds(30 * 24 * 3600), NOW))
                .isEqualTo(repository.statistics(NOW).loginUserCountLast30Days());
            assertThat(repository.count(null, NOW, NOW)).isEqualTo(2);
            assertThat(repository.count(null, null, NOW)).isEqualTo(6);
            assertThat(repository.count(null, from, null)).isEqualTo(4);
            // Name/email/nickname OR conditions must not bypass the login period.
            assertThat(repository.count("ALICE", from, NOW)).isOne();
            assertThat(repository.findPage("ALICE", 20, 0, from, NOW))
                .extracting(AdminUserDirectoryRepository.UserRecord::id).containsExactly(2L);
            assertThat(repository.count("%_", from, NOW)).isZero();
        }
    }

    private void verifyPageActivityCountsAndEntitlements(
        JdbcTemplate jdbc, AdminUserDirectoryRepository repository
    ) {
        jdbc.update("""
            insert into chat_thread (id, user_id, title, status, message_count, last_message_at, created_at, updated_at)
            values (1, 1, 'fixture', 'DELETED', 1, now(), now(), now())
            """);
        jdbc.update("""
            insert into chat_message (id, thread_id, user_id, role, content, created_at)
            values (1, 1, 1, 'USER', 'fixture', now())
            """);
        jdbc.update("""
            insert into chat_attachment
                (id, message_id, type, storage_provider, storage_key, mime_type, file_size_bytes, created_at)
            values (1, 1, 'IMAGE', 'LOCAL', 'fixture.png', 'image/png', 1, now())
            """);
        jdbc.update("""
            insert into chart_search_request (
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
                 'ANY_SYMBOL', 10, 0, now(), now())
            """);
        jdbc.update("""
            insert into community_post (
                id, category, author_id, title, content_document, content_text,
                content_schema_version, created_at, updated_at, deleted_at
            ) values
                (10, 'FREE', 1, 'live', '{"type":"doc"}', 'live', 1, now(), now(), null),
                (11, 'SUGGESTIONS', 1, 'live2', '{"type":"doc"}', 'live2', 1, now(), now(), null),
                (12, 'FREE', 1, 'deleted', '{"type":"doc"}', 'deleted', 1, now(), now(), now()),
                (13, 'FREE', 2, 'other', '{"type":"doc"}', 'other', 1, now(), now(), null)
            """);
        jdbc.update("""
            insert into community_comment (
                id, post_id, parent_comment_id, author_id, depth, content, is_deleted, created_at, updated_at
            ) values
                (20, 10, null, 1, 0, 'live', false, now(), now()),
                (21, 10, 20, 1, 1, 'reply', false, now(), now()),
                (22, 10, null, 1, 0, null, true, now(), now()),
                (23, 12, null, 1, 0, 'deleted post comment', false, now(), now()),
                (24, 13, null, 1, 0, 'another user post', false, now(), now()),
                (25, 10, null, 2, 0, 'other author', false, now(), now())
            """);

        var counts = repository.findActivityCounts(List.of(1L, 3L));
        assertThat(counts).containsEntry(1L, new AdminUserDirectoryRepository.ActivityCounts(3, 2, 3));
        assertThat(counts).doesNotContainKeys(2L, 3L);
        assertThat(repository.findActivityCounts(List.of(2L)))
            .containsEntry(2L, new AdminUserDirectoryRepository.ActivityCounts(1, 1, 1));
        assertThat(repository.findActivityCounts(List.of())).isEmpty();
        assertThat(repository.findPage("first@example.com", 20, 0, null, null).getFirst().lastLoginAt()).isEqualTo(NOW);

        jdbc.update("""
            insert into trading_journal_entitlement (
                user_account_id, tier, valid_from, valid_until, source, updated_by_user_account_id, created_at, updated_at
            ) values (1, 'PAID', now(), null, 'TEST', 3, now(), now()),
                     (2, 'FREE', now(), null, 'TEST', 3, now(), now())
            """);
        var journal = new TradingJournalRepository(jdbc);
        assertThat(journal.findJournalEntitlements(List.of(1L, 3L))).singleElement().satisfies(entitlement -> {
            assertThat(entitlement.userAccountId()).isEqualTo(1L);
            assertThat(entitlement.tier()).isEqualTo("PAID");
            assertThat(entitlement.validUntil()).isNull();
        });
        assertThat(journal.findJournalEntitlements(List.of())).isEmpty();
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(
            required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
        );
    }

    private String schemaUrl(String url, String schema) {
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }

    private String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required.");
        return value;
    }
}
