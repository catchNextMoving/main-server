package wcwdfu.weasel.search.service

import java.util.UUID

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry.Lease
import java.util.*

class ChartSearchStreamMetricsTest {
    private val meterRegistry = SimpleMeterRegistry()
    private val queryService: ChartSearchQueryService =
        Mockito.mock<ChartSearchQueryService>(ChartSearchQueryService::class.java)
    private val connectionRegistry: ChartSearchStreamConnectionRegistry =
        Mockito.mock<ChartSearchStreamConnectionRegistry>(ChartSearchStreamConnectionRegistry::class.java)
    private val service = ChartSearchStreamService(
        queryService,
        Mockito.mock<ChartSearchRedisEventPublisher>(ChartSearchRedisEventPublisher::class.java),
        connectionRegistry,
        meterRegistry,
        60000,
        3000
    )

    @BeforeEach
    fun setUp() {
        org.mockito.kotlin.whenever(connectionRegistry.acquire(ArgumentMatchers.anyLong(), org.mockito.kotlin.anyOrNull<String>()))
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                Lease(
                    invocation.getArgument<Long?>(0),
                    UUID.randomUUID(),
                    UUID.randomUUID()
                )
            })
        org.mockito.kotlin.whenever(connectionRegistry.renew(org.mockito.kotlin.anyOrNull<Lease>())).thenReturn(true)
    }

    @Test
    fun countsConnectionsNotUsersAndRemovesEachOnlyOnce() {
        org.mockito.kotlin.whenever(queryService.threadOwnerId("subject", 1L)).thenReturn(10L)
        org.mockito.kotlin.whenever(queryService.threadSnapshot("subject", 1L))
            .thenReturn(ChartSearchThreadSnapshot(1L, mutableListOf<ChartSearchStatusResponse>()))

        service.subscribe("subject", 1L, null)
        service.subscribe("subject", 1L, null)
        Assertions.assertThat(connections()).isEqualTo(2.0)

        service.closeForShutdown()
        service.closeForShutdown()

        Assertions.assertThat(connections()).isZero()
        Assertions.assertThat(meterRegistry.get("weasel.search.sse.duration").timer().count()).isEqualTo(2)
        Mockito.verify<ChartSearchStreamConnectionRegistry>(connectionRegistry, Mockito.times(2))
            .release(org.mockito.kotlin.anyOrNull<Lease>())
    }

    @Test
    fun failedSnapshotDoesNotLeakConnectionCount() {
        org.mockito.kotlin.whenever(queryService.threadOwnerId("subject", 1L)).thenReturn(10L)
        org.mockito.kotlin.whenever(queryService.threadSnapshot("subject", 1L)).thenThrow(
            IllegalStateException("snapshot failed")
        )

        Assertions.assertThatThrownBy(ThrowingCallable { service.subscribe("subject", 1L, null) }).isInstanceOf(
            IllegalStateException::class.java
        )

        Assertions.assertThat(connections()).isZero()
        Assertions.assertThat(meterRegistry.get("weasel.search.sse.duration").timer().count()).isEqualTo(1)
        Mockito.verify<ChartSearchStreamConnectionRegistry>(connectionRegistry).release(org.mockito.kotlin.anyOrNull<Lease>())
    }

    private fun connections(): Double { return meterRegistry.get("weasel.search.sse.connections").gauge().value() }
}
