package wcwdfu.weasel.search.service

import java.util.UUID

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.data.redis.connection.ReturnType
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.RedisScript
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.config.ChartSearchStreamConnectionProperties
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry.Lease
import java.util.*
import java.util.function.Consumer

class ChartSearchStreamConnectionRegistryTest {
    private val redis: StringRedisTemplate = Mockito.mock<StringRedisTemplate>(StringRedisTemplate::class.java)
    private val registry = ChartSearchStreamConnectionRegistry(
        redis, ChartSearchStreamConnectionProperties(4, 60000, "test", 15000)
    )

    @Test
    fun leaseScriptUsesRedisIntegerReplyContract() {
        org.mockito.kotlin.whenever(
            redis.execute<Long>(
                org.mockito.kotlin.any<RedisScript<Long>>(),
                org.mockito.kotlin.any<MutableList<String>>(),
                org.mockito.kotlin.anyVararg<Any>()
            )
        ).thenAnswer { invocation ->
            val script = invocation.arguments[0] as RedisScript<*>
            Assertions.assertThat(ReturnType.fromJavaType(script.resultType)).isEqualTo(ReturnType.INTEGER)
            0L
        }

        val lease = registry.acquire(1L, null)

        Assertions.assertThat(lease.userId).isEqualTo(1L)
    }

    @Test
    fun redisFailureRejectsNewConnectionsAndStopsRenewalWithoutBlockingCleanup() {
        org.mockito.kotlin.whenever(
            redis.execute<Any>(
                org.mockito.kotlin.anyOrNull<RedisScript<Any>>(),
                org.mockito.kotlin.any<MutableList<String>>(),
                org.mockito.kotlin.anyVararg<Any>()
            )
        )
            .thenThrow(DataAccessResourceFailureException("Redis unavailable"))
        val lease = Lease(1L, UUID.randomUUID(), UUID.randomUUID())

        Assertions.assertThatThrownBy(ThrowingCallable { registry.acquire(1L, null) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat(exception.status.value()).isEqualTo(503)
                    Assertions.assertThat(exception.code).isEqualTo("SSE_CONNECTION_REGISTRY_UNAVAILABLE")
                })
        Assertions.assertThat(registry.renew(lease)).isFalse()
        Assertions.assertThatCode(ThrowingCallable { registry.release(lease) }).doesNotThrowAnyException()
    }

    @Test
    fun missingRedisResultCannotSilentlyAdmitAnUntrackedConnection() {
        Assertions.assertThatThrownBy(ThrowingCallable { registry.acquire(1L, null) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat(exception.status.value()).isEqualTo(503)
                })
    }
}
