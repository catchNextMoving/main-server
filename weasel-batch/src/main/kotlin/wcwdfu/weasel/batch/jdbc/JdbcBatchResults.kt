package wcwdfu.weasel.batch.jdbc

import java.sql.Statement

/** Counts successful single-row upserts, including pgJDBC's rewritten batch results.  */
object JdbcBatchResults {
    fun countSingleRowUpserts(results: IntArray): Int {
        var affectedRows = 0
        for (result in results) {
            if (result == Statement.SUCCESS_NO_INFO) affectedRows++
            else if (result >= 0) affectedRows += result
            else throw IllegalStateException("JDBC batch contains an unsuccessful upsert result: " + result)
        }
        return affectedRows
    }
}
