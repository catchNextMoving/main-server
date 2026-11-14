package wcwdfu.weasel.payment.domain

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import wcwdfu.weasel.user.account.domain.InternationalPhoneNumber
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

class PaymentCustomerTest {
    @Test
    fun createsCustomerFromAccountWithValidatedPhoneNumber() {
        val user = user()
        user.updateContactPhone(InternationalPhoneNumber.parse("+82 10-1234-5678"))

        val customer = PaymentCustomer.from(user)

        Assertions.assertThat(customer.id).isEqualTo("google-sub")
        Assertions.assertThat(customer.fullName).isEqualTo("Google Name")
        Assertions.assertThat(customer.phoneNumber).isEqualTo("+821012345678")
        Assertions.assertThat(customer.email).isEqualTo("user@example.com")
    }

    @Test
    fun rejectsAccountWithoutPhoneNumber() {
        Assertions.assertThatThrownBy(ThrowingCallable { PaymentCustomer.from(user()) })
            .isInstanceOf(PaymentPhoneRequiredException::class.java)
    }

    private fun user(): UserAccount {
        return UserAccount(
            "google-sub", "user@example.com", true, "nickname", "Google Name",
            null, Instant.parse("2026-08-01T00:00:00Z")
        )
    }
}
