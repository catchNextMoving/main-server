package wcwdfu.weasel.batch.binance.importing.pending

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.lang.reflect.Method

class BinancePendingIngestionServiceTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun pendingIngestionShouldSuspendStepTransaction() {
        val ingest: Method = BinancePendingIngestionService::class.java.getDeclaredMethod(
            "ingest",
            BinancePendingIngestionRequest::class.java
        )

        val transactional = ingest.getAnnotation<Transactional?>(Transactional::class.java)

        Assertions.assertThat<Transactional?>(transactional).isNotNull()
        Assertions.assertThat<Propagation?>(transactional!!.propagation).isEqualTo(Propagation.NOT_SUPPORTED)
    }
}
