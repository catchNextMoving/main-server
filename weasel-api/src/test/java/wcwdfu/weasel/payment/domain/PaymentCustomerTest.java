package wcwdfu.weasel.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.user.account.domain.InternationalPhoneNumber;
import wcwdfu.weasel.user.account.domain.UserAccount;

class PaymentCustomerTest {

    @Test
    void createsCustomerFromAccountWithValidatedPhoneNumber() {
        UserAccount user = user();
        user.updateContactPhone(InternationalPhoneNumber.parse("+82 10-1234-5678"));

        PaymentCustomer customer = PaymentCustomer.from(user);

        assertThat(customer.id()).isEqualTo("google-sub");
        assertThat(customer.fullName()).isEqualTo("Google Name");
        assertThat(customer.phoneNumber()).isEqualTo("+821012345678");
        assertThat(customer.email()).isEqualTo("user@example.com");
    }

    @Test
    void rejectsAccountWithoutPhoneNumber() {
        assertThatThrownBy(() -> PaymentCustomer.from(user()))
            .isInstanceOf(PaymentPhoneRequiredException.class);
    }

    private UserAccount user() {
        return new UserAccount(
            "google-sub", "user@example.com", true, "nickname", "Google Name",
            null, Instant.parse("2026-08-01T00:00:00Z")
        );
    }
}
