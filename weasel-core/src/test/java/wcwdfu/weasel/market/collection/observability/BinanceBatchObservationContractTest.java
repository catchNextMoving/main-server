package wcwdfu.weasel.market.collection.observability;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BinanceBatchObservationContractTest {

    @Test
    void everyBatchOptionIsPublicAndKnownJobsHaveStableDescriptors() {
        assertThat(BinanceBatchOption.values())
            .allSatisfy(option -> assertThat(BinanceBatchObservationContract.publicParameters())
                .contains(option.parameterName()));
        assertThat(BinanceBatchObservationContract.descriptor(
            BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB
        )).satisfies(descriptor -> {
            assertThat(descriptor.jobType()).isEqualTo("HISTORICAL_MONTH_RECOVERY");
            assertThat(descriptor.category()).isEqualTo("RECOVERY");
        });
        assertThat(BinanceBatchObservationContract.warningMetrics())
            .contains(
                BinanceBatchObservationContract.WAITING_RUN_COUNT,
                BinanceBatchObservationContract.PENDING_SYMBOL_COUNT
            )
            .isSubsetOf(BinanceBatchObservationContract.publicMetrics());
    }
}
