package wcwdfu.weasel.payment.domain;

import wcwdfu.weasel.user.account.domain.UserAccount;

public record PaymentCustomer(
    String id,
    String fullName,
    String phoneNumber,
    String email
) {

    public static PaymentCustomer from(UserAccount user) {
        if (user.getContactPhoneE164() == null || user.getContactPhoneE164().isBlank()) {
            throw new PaymentPhoneRequiredException();
        }
        return new PaymentCustomer(
            user.getGoogleSub(),
            user.getName(),
            user.getContactPhoneE164(),
            user.getEmail()
        );
    }
}
