package wcwdfu.weasel.search.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.RedisScript
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.config.GuestSearchProperties
import java.util.function.Consumer

class GuestSearchAdmissionPolicyTest {
    @Test
    fun failsClosedWhenRedisIsUnavailable() {
        val redis: StringRedisTemplate = Mockito.mock<StringRedisTemplate>(StringRedisTemplate::class.java)
        org.mockito.kotlin.whenever(
            redis.execute<Any>(
                org.mockito.kotlin.any<RedisScript<Any>>(),
                org.mockito.kotlin.any<MutableList<String>>(),
                org.mockito.kotlin.anyVararg<Any>()
            )
        )
            .thenThrow(DataAccessResourceFailureException("offline"))
        val policy = GuestSearchAdmissionPolicy(
            redis, GuestSearchProperties(
                10, 10, 3600, 2, 120,
                "test", "", false, 8388608, 16000000
            )
        )
        Assertions.assertThatThrownBy(ThrowingCallable { policy.acquire(GuestSearchIdentity.Identity("cookie", "ip")) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { error: ChatApiException ->
                    Assertions.assertThat(error.code).isEqualTo("GUEST_SEARCH_LIMITER_UNAVAILABLE")
                    Assertions.assertThat(error.status.value()).isEqualTo(503)
                })
    }
}
