package wcwdfu.weasel.batch.binance.importing.pending;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

class BinancePendingIngestionServiceTest {

    @Test
    void pendingIngestionShouldSuspendStepTransaction() throws Exception {
        Method ingest = BinancePendingIngestionService.class.getDeclaredMethod(
            "ingest",
            BinancePendingIngestionRequest.class
        );

        Transactional transactional = ingest.getAnnotation(Transactional.class);

        assertThat(transactional).isNotNull();
        assertThat(transactional.propagation()).isEqualTo(Propagation.NOT_SUPPORTED);
    }
}
