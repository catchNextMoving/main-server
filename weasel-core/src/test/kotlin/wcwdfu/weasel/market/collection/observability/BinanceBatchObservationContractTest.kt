package wcwdfu.weasel.market.collection.observability

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Test

class BinanceBatchObservationContractTest {
    @Test
    fun everyBatchOptionIsPublicAndKnownJobsHaveStableDescriptors() {
        Assertions.assertThat<BinanceBatchOption?>(BinanceBatchOption.entries.toTypedArray())
            .allSatisfy(ThrowingConsumer { option: BinanceBatchOption ->
                Assertions.assertThat<String?>(
                    BinanceBatchObservationContract.publicParameters()
                )
                    .contains(option.parameterName())
            })
        Assertions.assertThat<BinanceBatchObservationContract.Descriptor?>(
            BinanceBatchObservationContract.descriptor(
                BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB
            )
        ).satisfies(ThrowingConsumer { descriptor: BinanceBatchObservationContract.Descriptor? ->
            Assertions.assertThat(descriptor!!.jobType).isEqualTo("HISTORICAL_MONTH_RECOVERY")
            Assertions.assertThat(descriptor.category).isEqualTo("RECOVERY")
        })
        Assertions.assertThat<String?>(BinanceBatchObservationContract.warningMetrics())
            .contains(
                BinanceBatchObservationContract.WAITING_RUN_COUNT,
                BinanceBatchObservationContract.PENDING_SYMBOL_COUNT
            )
            .isSubsetOf(BinanceBatchObservationContract.publicMetrics())
    }
}
