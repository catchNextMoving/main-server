package wcwdfu.weasel.batch.jdbc

import java.util.Properties

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.util.*

@Tag("medium")
class JdbcBatchResultsIntegrationTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun rewrittenAndOrdinaryVectorUpsertsKeepAccurateCounts() {
        for (rewrite in booleanArrayOf(false, true)) {
            val properties = Properties()
            properties.setProperty("user", System.getenv("DB_LOCAL_USERNAME"))
            properties.setProperty("password", System.getenv("DB_LOCAL_PASSWORD"))
            properties.setProperty("reWriteBatchedInserts", rewrite.toString())
            DriverManager.getConnection(System.getenv("DB_LOCAL_URL"), properties).use { connection ->
                connection.setAutoCommit(false)
                try {
                    connection.createStatement().use { statement ->
                        statement.execute("create temporary table batch_result_probe (id bigint primary key, embedding vector(3)) on commit drop")
                    }
                    for (pass in 0..1) {
                        connection.prepareStatement(
                            """insert into batch_result_probe(id, embedding) values (?, ?::vector)
on conflict(id) do update set embedding = excluded.embedding"""
                        ).use { statement ->
                            for (i in 0..512) {
                                statement.setLong(1, i.toLong())
                                statement.setString(2, "[" + pass + ",2,3]")
                                statement.addBatch()
                            }
                            Assertions.assertThat(JdbcBatchResults.countSingleRowUpserts(statement.executeBatch()))
                                .`as`("rewrite=%s, pass=%s", rewrite, pass).isEqualTo(513)
                        }
                    }
                    connection.createStatement().use { statement ->
                        statement.executeQuery("select count(*) from batch_result_probe where embedding = '[1,2,3]'::vector")
                            .use { rows ->
                                rows.next()
                                Assertions.assertThat(rows.getInt(1)).isEqualTo(513)
                            }
                    }
                } finally {
                    connection.rollback()
                }
            }
        }
    }
}
