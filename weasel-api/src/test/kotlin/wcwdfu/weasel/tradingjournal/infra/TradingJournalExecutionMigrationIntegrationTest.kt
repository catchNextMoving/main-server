package wcwdfu.weasel.tradingjournal.infra

import java.util.UUID
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.*
import java.time.Duration
import java.time.Instant
import java.util.*

@Tag("medium")
class TradingJournalExecutionMigrationIntegrationTest {
    @Test
    fun firstRolloutRequeuesLegacyRunningWorkWithoutResettingItsDataOrDownload() {
        val schema = "journal_lease_migration_it_" + UUID.randomUUID().toString().replace("-", "")
        val url = required("TEST_DB_URL")
        val legacy = Flyway.configure().dataSource(url, required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema).defaultSchema(schema).locations("classpath:db/migration")
            .target("50").cleanDisabled(false).load()
        try {
            legacy.migrate()
            val source = DriverManagerDataSource(
                url + (if (url.contains("?")) "&" else "?") + "currentSchema=" + schema,
                required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
            )
            val jdbc = JdbcTemplate(source)
            jdbc.update(
                """insert into user_account (id, google_sub, email, email_verified, nickname, name, status, role,
    last_login_at, created_at, updated_at)
values (1, 'lease-migration', 'lease@example.com', true, 'lease-user', 'Lease', 'ACTIVE', 'USER', now(), now(), now())"""
            )
            val repository = TradingJournalRepository(jdbc)
            val connection = repository.upsertConnection(
                1, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3),
                byteArrayOf(4), "lease-key", "lease-alias"
            )
            val id = UUID.randomUUID()
            val asOf = Instant.parse("2026-09-30T00:00:00Z")
            repository.createJob(id, connection, "INITIAL", asOf.minusSeconds(1000), asOf)
            repository.createDownloadWindows(
                id,
                java.util.List.of<DownloadWindow>(DownloadWindow("TRADE", asOf.minusSeconds(1000), asOf))
            )
            repository.updateDownload(id, "TRADE", asOf.minusSeconds(1000), "existing-download", "POLLING")
            jdbc.update("update trading_sync_job set status = 'RUNNING', imported_fill_count = 12 where id = ?", id)
            jdbc.update(
                """insert into trading_sync_http_checkpoint (sync_job_id, request_hash, response_json) values (?, 'page', '[]')""", id
            )
            repository.reserveArchiveRequest(connection, "TRADE", Instant.now())

            Flyway.configure().dataSource(url, required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
                .schemas(schema).defaultSchema(schema).locations("classpath:db/migration").load().migrate()
            Assertions.assertThat<SyncJobRecord?>(repository.findJob(connection, id)).get()
                .satisfies(ThrowingConsumer { job: SyncJobRecord ->
                    Assertions.assertThat(job.status).isEqualTo("QUEUED")
                    Assertions.assertThat(job.importedFills).isEqualTo(12)
                })
            Assertions.assertThat<DownloadWindowRecord?>(repository.findDownloadWindows(id)).singleElement().satisfies(
                ThrowingConsumer { window: DownloadWindowRecord ->
                    Assertions.assertThat(window.status).isEqualTo("POLLING")
                    Assertions.assertThat(window.downloadId).isEqualTo("existing-download")
                })
            Assertions.assertThat(
                jdbc.queryForObject<Int>(
                    "select count(*) from trading_sync_http_checkpoint",
                    Int::class.java
                )
            ).isEqualTo(1)
            Assertions.assertThat(
                jdbc.queryForObject<Int>(
                    "select count(*) from trading_archive_request_usage",
                    Int::class.java
                )
            ).isEqualTo(1)
            val jobs = TradingJournalJobRepository(
                jdbc, DataSourceTransactionManager(source),
                Duration.ofSeconds(120), Duration.ofSeconds(20)
            )
            Assertions.assertThat<Claim?>(jobs.claimNext("green")).get().satisfies(ThrowingConsumer { job: Claim ->
                Assertions.assertThat<UUID?>(job.id).isEqualTo(id)
                Assertions.assertThat(job.asOf).isEqualTo(asOf)
            })
        } finally {
            legacy.clean()
        }
    }

    private fun required(name: String?): String {
        val value = System.getenv(name)
        check(!(value == null || value.isBlank())) { name + " is required." }
        return value
    }
}
