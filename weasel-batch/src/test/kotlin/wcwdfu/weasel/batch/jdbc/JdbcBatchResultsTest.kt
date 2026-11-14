package wcwdfu.weasel.batch.jdbc

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import java.sql.Statement

class JdbcBatchResultsTest {
    @Test
    fun countsOrdinaryAndRewrittenSingleRowUpserts() {
        Assertions.assertThat(JdbcBatchResults.countSingleRowUpserts(intArrayOf(1, 1, 0))).isEqualTo(2)
        Assertions.assertThat(
            JdbcBatchResults.countSingleRowUpserts(
                intArrayOf(
                    Statement.SUCCESS_NO_INFO, Statement.SUCCESS_NO_INFO, 1
                )
            )
        ).isEqualTo(3)
        Assertions.assertThat(JdbcBatchResults.countSingleRowUpserts(IntArray(0))).isZero()
    }

    @Test
    fun neverReportsFailedEntriesAsSuccessful() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            JdbcBatchResults.countSingleRowUpserts(
                intArrayOf(
                    1,
                    Statement.EXECUTE_FAILED
                )
            )
        })
            .isInstanceOf(IllegalStateException::class.java)
    }
}
