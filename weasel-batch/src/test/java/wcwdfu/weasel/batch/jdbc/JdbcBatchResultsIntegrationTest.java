package wcwdfu.weasel.batch.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import java.util.Properties;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("medium")
class JdbcBatchResultsIntegrationTest {
    @Test
    void rewrittenAndOrdinaryVectorUpsertsKeepAccurateCounts() throws Exception {
        for (boolean rewrite : new boolean[] {false, true}) {
            Properties properties = new Properties();
            properties.setProperty("user", System.getenv("DB_LOCAL_USERNAME"));
            properties.setProperty("password", System.getenv("DB_LOCAL_PASSWORD"));
            properties.setProperty("reWriteBatchedInserts", Boolean.toString(rewrite));
            try (var connection = DriverManager.getConnection(System.getenv("DB_LOCAL_URL"), properties)) {
                connection.setAutoCommit(false);
                try {
                    try (var statement = connection.createStatement()) {
                        statement.execute("create temporary table batch_result_probe (id bigint primary key, embedding vector(3)) on commit drop");
                    }
                    for (int pass = 0; pass < 2; pass++) {
                        try (var statement = connection.prepareStatement("""
                            insert into batch_result_probe(id, embedding) values (?, ?::vector)
                            on conflict(id) do update set embedding = excluded.embedding
                            """)) {
                            for (int i = 0; i < 513; i++) {
                                statement.setLong(1, i);
                                statement.setString(2, "[" + pass + ",2,3]");
                                statement.addBatch();
                            }
                            assertThat(JdbcBatchResults.countSingleRowUpserts(statement.executeBatch()))
                                .as("rewrite=%s, pass=%s", rewrite, pass).isEqualTo(513);
                        }
                    }
                    try (var statement = connection.createStatement();
                         var rows = statement.executeQuery("select count(*) from batch_result_probe where embedding = '[1,2,3]'::vector")) {
                        rows.next();
                        assertThat(rows.getInt(1)).isEqualTo(513);
                    }
                } finally {
                    connection.rollback();
                }
            }
        }
    }
}
