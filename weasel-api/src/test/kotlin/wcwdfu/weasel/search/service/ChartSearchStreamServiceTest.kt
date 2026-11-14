package wcwdfu.weasel.search.service

import java.util.UUID

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.http.HttpStatus
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter.DataWithMediaType
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry.Lease
import java.io.IOException
import java.util.*
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Consumer
import java.util.stream.Collectors

class ChartSearchStreamServiceTest {
    private val queries: ChartSearchQueryService =
        Mockito.mock<ChartSearchQueryService>(ChartSearchQueryService::class.java)
    private val publisher: ChartSearchRedisEventPublisher? =
        Mockito.mock<ChartSearchRedisEventPublisher>(ChartSearchRedisEventPublisher::class.java)
    private val registry: ChartSearchStreamConnectionRegistry =
        Mockito.mock<ChartSearchStreamConnectionRegistry>(ChartSearchStreamConnectionRegistry::class.java)
    private val service = ChartSearchStreamService(
        queries, publisher!!, registry, SimpleMeterRegistry(), 1800000, 3000
    )
    private val lease = Lease(1L, UUID.randomUUID(), UUID.randomUUID())

    @BeforeEach
    fun setUp() {
        org.mockito.kotlin.whenever(queries.threadOwnerId("sub", 10L)).thenReturn(1L)
        org.mockito.kotlin.whenever(queries.threadSnapshot("sub", 10L))
            .thenReturn(ChartSearchThreadSnapshot(1L, mutableListOf<ChartSearchStatusResponse>()))
        org.mockito.kotlin.whenever(registry.acquire(1L, null)).thenReturn(lease)
        org.mockito.kotlin.whenever(registry.renew(org.mockito.kotlin.anyOrNull<Lease>())).thenReturn(true)
    }

    @Test
    fun allStateEventsKeepTheStableReconnectIdAndShutdownReleasesTheSlot() {
        val emitter = service.subscribe("sub", 10L, null)
        service.deliver(1L, 10L, event())
        service.heartbeat()
        service.closeForShutdown()
        service.closeForShutdown()

        Assertions.assertThat(bufferedText(emitter))
            .contains("event:connected", "event:snapshot", "event:chart-search", "event:server-restarting")
            .contains("retry:3000", "id:" + lease.eventId())
        Assertions.assertThat<String?>(bufferedText(emitter)!!.split(("id:" + lease.eventId()).toRegex()).toTypedArray())
            .hasSize(5)
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry, Mockito.times(1)).release(lease)
        Mockito.clearInvocations<ChartSearchStreamConnectionRegistry?>(registry)
        service.heartbeat()
        service.deliver(1L, 10L, event())
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry, Mockito.never())
            .renew(org.mockito.kotlin.anyOrNull<Lease>())
    }

    @Test
    fun initializationFailureReleasesItsLease() {
        org.mockito.kotlin.whenever(queries.threadSnapshot("sub", 10L))
            .thenThrow(IllegalStateException("DB unavailable"))

        Assertions.assertThatThrownBy(ThrowingCallable { service.subscribe("sub", 10L, null) })
            .hasMessage("DB unavailable")

        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry).release(lease)
        service.heartbeat()
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry, Mockito.never())
            .renew(org.mockito.kotlin.anyOrNull<Lease>())
    }

    @Test
    fun exhaustedQuotaDoesNotLoadSnapshotOrRegisterAnEmitter() {
        org.mockito.kotlin.whenever(registry.acquire(1L, null)).thenThrow(
            ChatApiException(
                HttpStatus.TOO_MANY_REQUESTS, "ACCOUNT_SSE_CONNECTION_LIMIT_EXCEEDED", "Full", java.util.Map.of<String, Any?>()
            )
        )

        Assertions.assertThatThrownBy(ThrowingCallable { service.subscribe("sub", 10L, null) })
            .isInstanceOf(ChatApiException::class.java)

        Mockito.verify<ChartSearchQueryService>(queries, Mockito.never())
            .threadSnapshot(org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.anyOrNull<Long>())
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry, Mockito.never())
            .release(org.mockito.kotlin.anyOrNull<Lease>())
    }

    @Test
    fun lostLeaseClosesTheConnectionBeforeSendingFurtherEvents() {
        val emitter = service.subscribe("sub", 10L, null)
        org.mockito.kotlin.whenever(registry.renew(lease)).thenReturn(false)

        service.deliver(1L, 10L, event())
        service.heartbeat()

        Assertions.assertThat(bufferedText(emitter)).doesNotContain("event:chart-search")
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry, Mockito.times(1)).release(lease)
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun failedEmitterCleanupDoesNotInterruptDeliveryAndReleasesResourcesOnce() {
        val failedLease = Lease(1L, UUID.randomUUID(), UUID.randomUUID())
        val healthyLease = Lease(1L, UUID.randomUUID(), UUID.randomUUID())
        org.mockito.kotlin.whenever(registry.acquire(1L, null)).thenReturn(failedLease, healthyLease)
        val failedEmitter: SseEmitter? = Mockito.mock<SseEmitter>(SseEmitter::class.java)
        val healthyEmitter: SseEmitter? = Mockito.mock<SseEmitter>(SseEmitter::class.java)
        val failedSendCount = AtomicInteger()
        Mockito.doAnswer(Answer { ignored: InvocationOnMock ->
            if (failedSendCount.incrementAndGet() >= 3) throw IOException("client disconnected")
            null
        }).`when`<SseEmitter?>(failedEmitter).send(org.mockito.kotlin.any<SseEventBuilder>())
        Mockito.doThrow(IllegalStateException("AsyncContext already failed")).`when`<SseEmitter?>(failedEmitter)
            .complete()
        val meterRegistry = SimpleMeterRegistry()
        val emitterIndex = AtomicInteger()
        val isolatedService: ChartSearchStreamService = object : ChartSearchStreamService(
            queries, publisher!!, registry, meterRegistry, 1800000, 3000
        ) {
            override fun createEmitter(): SseEmitter? {
                return if (emitterIndex.getAndIncrement() == 0) failedEmitter else healthyEmitter
            }
        }
        isolatedService.subscribe("sub", 10L, null)
        isolatedService.subscribe("sub", 10L, null)

        Assertions.assertThatCode(ThrowingCallable { isolatedService.deliver(1L, 10L, event()) })
            .doesNotThrowAnyException()

        Mockito.verify<SseEmitter>(failedEmitter, Mockito.times(3))
            .send(org.mockito.kotlin.any<SseEventBuilder>())
        Mockito.verify<SseEmitter>(healthyEmitter, Mockito.times(3))
            .send(org.mockito.kotlin.any<SseEventBuilder>())
        Mockito.verify<SseEmitter>(failedEmitter, Mockito.times(1)).complete()
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry, Mockito.times(1)).release(failedLease)
        Assertions.assertThat(meterRegistry.get("weasel.search.sse.connections").gauge().value()).isEqualTo(1.0)
        Assertions.assertThat(meterRegistry.get("weasel.search.sse.duration").timer().count()).isEqualTo(1)

        isolatedService.deliver(1L, 10L, event())
        isolatedService.closeForShutdown()
        isolatedService.closeForShutdown()

        Mockito.verify<SseEmitter>(failedEmitter, Mockito.times(3))
            .send(org.mockito.kotlin.any<SseEventBuilder>())
        Mockito.verify<SseEmitter>(healthyEmitter, Mockito.times(5))
            .send(org.mockito.kotlin.any<SseEventBuilder>())
        Mockito.verify<SseEmitter>(healthyEmitter, Mockito.times(1)).complete()
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry, Mockito.times(1)).release(healthyLease)
        Assertions.assertThat(meterRegistry.get("weasel.search.sse.connections").gauge().value()).isZero()
        Assertions.assertThat(meterRegistry.get("weasel.search.sse.duration").timer().count()).isEqualTo(2)
    }

    @Test
    fun reconnectClosesSupersededLocalConnectionWithoutReleasingTheNewOwner() {
        service.subscribe("sub", 10L, null)
        val replacement = Lease(1L, lease.connectionId, UUID.randomUUID())
        org.mockito.kotlin.whenever(registry.acquire(1L, lease.eventId())).thenReturn(replacement)
        org.mockito.kotlin.whenever(registry.renew(lease)).thenReturn(false)

        service.subscribe("sub", 10L, lease.eventId())

        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry).release(lease)
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry, Mockito.never()).release(replacement)
        service.closeForShutdown()
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry).release(replacement)
    }

    @Test
    fun shutdownRejectsNewSubscriptionsAndLeavesNoLeaseBehind() {
        service.closeForShutdown()

        Assertions.assertThatThrownBy(ThrowingCallable { service.subscribe("sub", 10L, null) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat<HttpStatus?>(exception.status)
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                })

        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry, Mockito.never())
            .acquire(org.mockito.kotlin.anyOrNull<Long>(), org.mockito.kotlin.anyOrNull<String>())
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry, Mockito.never())
            .release(org.mockito.kotlin.anyOrNull<Lease>())
    }

    private fun event(): ChartSearchStreamEvent {
        return ChartSearchStreamEvent(100L, 10L, 20L, 30L, "RUNNING", "SEARCHING", java.util.Map.of<String, Any?>(), null)
    }

    private fun bufferedText(emitter: SseEmitter): String? {
        val events = ReflectionTestUtils.getField(emitter, "earlySendAttempts") as MutableSet<DataWithMediaType>?
        return events!!.stream().map<Any?> { obj: DataWithMediaType -> obj.getData() }
            .filter { o: Any? -> String::class.java.isInstance(o) }
            .map<String> { obj: Any? -> String::class.java.cast(obj) }.collect(Collectors.joining())
    }
}
