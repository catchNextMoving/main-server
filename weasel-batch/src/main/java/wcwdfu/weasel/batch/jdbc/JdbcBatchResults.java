package wcwdfu.weasel.batch.jdbc;

import java.sql.Statement;

/** Counts successful single-row upserts, including pgJDBC's rewritten batch results. */
public final class JdbcBatchResults {
    private JdbcBatchResults() {
    }

    public static int countSingleRowUpserts(int[] results) {
        int affectedRows = 0;
        for (int result : results) {
            if (result == Statement.SUCCESS_NO_INFO) affectedRows++;
            else if (result >= 0) affectedRows += result;
            else throw new IllegalStateException("JDBC batch contains an unsuccessful upsert result: " + result);
        }
        return affectedRows;
    }
}
