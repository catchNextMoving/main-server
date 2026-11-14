package wcwdfu.weasel.payment

import java.lang.reflect.InvocationTargetException
import java.time.Clock
import java.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.auth.service.AuthApiException
import wcwdfu.weasel.auth.service.AuthMeService
import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.domain.UserSubscription
import wcwdfu.weasel.payment.infra.PortOnePayment
import wcwdfu.weasel.payment.service.OneTimePaymentService
import wcwdfu.weasel.payment.service.PortOneWebhookService

class FinanceNullableContractTest {
    @Test
    fun nullProfileRequestReachesTheExistingValidation() {
        val service = AuthMeService(mock(), mock(), mock(), mock(), Clock.systemUTC())
        assertThatThrownBy { service.updateMe("user", null) }
            .isInstanceOfSatisfying(AuthApiException::class.java) { exception ->
                assertThat(exception.status).isEqualTo(HttpStatus.BAD_REQUEST)
                assertThat(exception.code).isEqualTo("INVALID_PROFILE_REQUEST")
            }
    }

    @Test
    fun nullWebhookPayloadReachesTheExistingValidation() {
        val service = PortOneWebhookService(JsonMapper.builder().build(), mock(), mock(), mock(), mock(), mock())
        assertThatThrownBy { service.handle(null, HttpHeaders()) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessage("PortOne webhook payload is required.")
    }

    @Test
    fun nullPreparedPaymentIdKeepsTheJavaValidationContract() {
        val service = OneTimePaymentService(mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock())
        val payment = PortOnePayment("payment", "PAID", 100, "KRW", null, null, null)
        assertThatThrownBy { invoke(service, "confirmPreparedPayment", arrayOf(String::class.java, PortOnePayment::class.java), null, payment) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessage("paymentId is required.")
    }

    @Test
    fun nullSubscriptionPeriodStartKeepsTheJavaValidationContract() {
        assertThatThrownBy { activate(null, Instant.parse("2026-12-01T00:00:00Z")) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessage("Subscription period is invalid.")
    }

    @Test
    fun nullSubscriptionPeriodEndKeepsTheJavaValidationContract() {
        assertThatThrownBy { activate(Instant.parse("2026-11-01T00:00:00Z"), null) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessage("Subscription period is invalid.")
    }

    @Test
    fun nullImmediatePlanKeepsTheJavaValidationContract() {
        val subscription = UserSubscription(null, null, null)
        assertThatThrownBy { invoke(subscription, "applyImmediatePlanChange", arrayOf(PaymentProduct::class.java, Long::class.javaPrimitiveType!!), null, 0L) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessage("Target subscription plan is required.")
    }

    @Test
    fun nullScheduledPlanKeepsTheJavaValidationContract() {
        assertThatThrownBy { invoke(UserSubscription(null, null, null), "schedulePlanChange", arrayOf(PaymentProduct::class.java), null) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessage("Target subscription plan is required.")
    }

    private fun activate(start: Instant?, end: Instant?) {
        invoke(UserSubscription(null, null, null), "activate", arrayOf(Instant::class.java, Instant::class.java, Int::class.javaPrimitiveType!!), start, end, 1)
    }

    // Reflection reproduces nullable calls from Java without changing production signatures before the red run.
    private fun invoke(target: Any, name: String, types: Array<Class<*>>, vararg arguments: Any?) {
        try { target.javaClass.getMethod(name, *types).invoke(target, *arguments) } catch (exception: InvocationTargetException) { throw exception.targetException }
    }
}