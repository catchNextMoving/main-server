package wcwdfu.weasel.tradingjournal.infra

import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID

@Tag("medium")
class TradingJournalMigrationVersionIntegrationTest {
    @TempDir
    lateinit var legacyMigrations: Path

    @Test
    fun freshInstallationBackfillsV53AndMaintainsWalletCounts() = withSchema { schema ->
        flyway(schema, "51").migrate()
        seedWallet(schema)
        flyway(schema).migrate()
        verifyWalletTriggers(schema)
        flyway(schema).validate()
        assertThat(number(schema, "select count(*) from flyway_schema_history where version in ('52','53') and success")).isEqualTo(2)
    }

    @Test
    fun existingAggregateV52CanBecomeV53WithoutReapplyingItsData() = withSchema { schema ->
        flyway(schema, "51").migrate()
        seedWallet(schema)
        val originalName = "V52__add_trading_journal_read_aggregates.sql"
        javaClass.getResourceAsStream("/db/migration/V53__add_trading_journal_read_aggregates.sql")!!.use {
            Files.copy(it, legacyMigrations.resolve(originalName))
        }
        Flyway.configure().dataSource(url(), username(), password()).schemas(schema).defaultSchema(schema)
            .locations("filesystem:$legacyMigrations").ignoreMigrationPatterns("*:missing").load().migrate()
        assertThat(number(schema, "select wallet_count from trading_storage_summary where connection_id=1")).isEqualTo(1)
        connection(schema).use { db ->
            db.createStatement().use {
                assertThat(it.executeUpdate("""
                    update flyway_schema_history set version='53', script='V53__add_trading_journal_read_aggregates.sql'
                    where version='52' and script='$originalName' and checksum=70119259 and success
                """.trimIndent())).isEqualTo(1)
            }
        }
        val result = Flyway.configure().dataSource(url(), username(), password()).schemas(schema).defaultSchema(schema)
            .locations("classpath:db/migration").outOfOrder(true).load().migrate()
        assertThat(result.migrationsExecuted).isEqualTo(1)
        assertThat(number(schema, "select required_artifact_count from search_engine_definition where engine_id='v2'")).isEqualTo(56)
        verifyWalletTriggers(schema)
        flyway(schema).validate()
        assertThat(flyway(schema).migrate().migrationsExecuted).isZero()
    }

    private fun verifyWalletTriggers(schema: String) {
        assertThat(number(schema, "select wallet_count from trading_storage_summary where connection_id=1")).isEqualTo(1)
        connection(schema).use { db ->
            db.autoCommit = false
            db.createStatement().use { it.executeUpdate("delete from trading_wallet_transaction where connection_id=1") }
            db.createStatement().use { statement ->
                statement.executeQuery("select wallet_count from trading_storage_summary where connection_id=1").use {
                    it.next()
                    assertThat(it.getLong(1)).isZero()
                }
            }
            db.rollback()
        }
        assertThat(number(schema, "select wallet_count from trading_storage_summary where connection_id=1")).isEqualTo(1)
        assertThat(number(schema, "select count(*) from trading_wallet_transaction where connection_id=1")).isEqualTo(1)
    }

    private fun seedWallet(schema: String) = connection(schema).use { db ->
        db.createStatement().use {
            it.execute("""
                insert into user_account(id,google_sub,email,email_verified,nickname,name,status,role,last_login_at,created_at,updated_at)
                values(1,'migration-test','migration@example.com',true,'migration-test','Migration','ACTIVE','USER',now(),now(),now());
                insert into trading_exchange_connection(id,user_account_id,exchange,market_type,api_key_fingerprint,status,created_at,updated_at)
                values(1,1,'BINANCE','USD_M_FUTURES','migration-test','DISABLED',now(),now());
                insert into trading_wallet_transaction(connection_id,direction,exchange_record_id,asset,amount,status_original,status_normalized,occurred_at,created_at,updated_at)
                values(1,'DEPOSIT','migration-test','USDT',10,'SUCCESS','SUCCESS',now(),now(),now());
            """.trimIndent())
        }
    }

    private fun withSchema(action: (String) -> Unit) {
        val schema = "journal_migration_it_" + UUID.randomUUID().toString().replace("-", "")
        try { action(schema) } finally {
            Flyway.configure().dataSource(url(), username(), password()).schemas(schema).defaultSchema(schema)
                .cleanDisabled(false).load().clean()
        }
    }

    private fun flyway(schema: String, target: String = "latest"): Flyway = Flyway.configure()
        .dataSource(url(), username(), password()).schemas(schema).defaultSchema(schema)
        .locations("classpath:db/migration").target(target).load()

    private fun connection(schema: String): Connection = DriverManager.getConnection(url(), username(), password()).apply { setSchema(schema) }
    private fun url(): String = requireNotNull(System.getenv("TEST_DB_URL"))
    private fun username(): String = requireNotNull(System.getenv("TEST_DB_USERNAME"))
    private fun password(): String = requireNotNull(System.getenv("TEST_DB_PASSWORD"))
    private fun number(schema: String, sql: String): Long = connection(schema).use { db ->
        db.createStatement().use { statement ->
            statement.executeQuery(sql).use {
                it.next()
                it.getLong(1)
            }
        }
    }
}
