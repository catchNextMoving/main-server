package wcwdfu.weasel.batch.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Statement;
import org.junit.jupiter.api.Test;

class JdbcBatchResultsTest {
    @Test
    void countsOrdinaryAndRewrittenSingleRowUpserts() {
        assertThat(JdbcBatchResults.countSingleRowUpserts(new int[] {1, 1, 0})).isEqualTo(2);
        assertThat(JdbcBatchResults.countSingleRowUpserts(new int[] {
            Statement.SUCCESS_NO_INFO, Statement.SUCCESS_NO_INFO, 1
        })).isEqualTo(3);
        assertThat(JdbcBatchResults.countSingleRowUpserts(new int[0])).isZero();
    }

    @Test
    void neverReportsFailedEntriesAsSuccessful() {
        assertThatThrownBy(() -> JdbcBatchResults.countSingleRowUpserts(new int[] {1, Statement.EXECUTE_FAILED}))
            .isInstanceOf(IllegalStateException.class);
    }
}
