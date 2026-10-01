package wcwdfu.weasel.tradingjournal.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow;

@Tag("medium")
class TradingJournalExecutionMigrationIntegrationTest {

    @Test
    void firstRolloutRequeuesLegacyRunningWorkWithoutResettingItsDataOrDownload() {
        String schema = "journal_lease_migration_it_" + UUID.randomUUID().toString().replace("-", "");
        String url = required("TEST_DB_URL");
        var legacy = Flyway.configure().dataSource(url, required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema).defaultSchema(schema).locations("classpath:db/migration")
            .target("50").cleanDisabled(false).load();
        try {
            legacy.migrate();
            var source = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,
                required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"));
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                insert into user_account (id, google_sub, email, email_verified, nickname, name, status, role,
                    last_login_at, created_at, updated_at)
                values (1, 'lease-migration', 'lease@example.com', true, 'lease-user', 'Lease', 'ACTIVE', 'USER', now(), now(), now())
                """);
            var repository = new TradingJournalRepository(jdbc);
            long connection = repository.upsertConnection(1, new byte[] {1}, new byte[] {2}, new byte[] {3},
                new byte[] {4}, "lease-key", "lease-alias");
            UUID id = UUID.randomUUID();
            Instant asOf = Instant.parse("2026-09-30T00:00:00Z");
            repository.createJob(id, connection, "INITIAL", asOf.minusSeconds(1000), asOf);
            repository.createDownloadWindows(id, List.of(new DownloadWindow("TRADE", asOf.minusSeconds(1000), asOf)));
            repository.updateDownload(id, "TRADE", asOf.minusSeconds(1000), "existing-download", "POLLING");
            jdbc.update("update trading_sync_job set status = 'RUNNING', imported_fill_count = 12 where id = ?", id);
            jdbc.update("""
                insert into trading_sync_http_checkpoint (sync_job_id, request_hash, response_json) values (?, 'page', '[]')
                """, id);
            repository.reserveArchiveRequest(connection, "TRADE", Instant.now());

            Flyway.configure().dataSource(url, required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
                .schemas(schema).defaultSchema(schema).locations("classpath:db/migration").load().migrate();
            assertThat(repository.findJob(connection, id)).get().satisfies(job -> {
                assertThat(job.status()).isEqualTo("QUEUED");
                assertThat(job.importedFills()).isEqualTo(12);
            });
            assertThat(repository.findDownloadWindows(id)).singleElement().satisfies(window -> {
                assertThat(window.status()).isEqualTo("POLLING");
                assertThat(window.downloadId()).isEqualTo("existing-download");
            });
            assertThat(jdbc.queryForObject("select count(*) from trading_sync_http_checkpoint", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from trading_archive_request_usage", Integer.class)).isEqualTo(1);
            var jobs = new TradingJournalJobRepository(jdbc, new DataSourceTransactionManager(source),
                Duration.ofSeconds(120), Duration.ofSeconds(20));
            assertThat(jobs.claimNext("green")).get().satisfies(job -> {
                assertThat(job.id()).isEqualTo(id);
                assertThat(job.asOf()).isEqualTo(asOf);
            });
        } finally {
            legacy.clean();
        }
    }

    private String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required.");
        return value;
    }
}
