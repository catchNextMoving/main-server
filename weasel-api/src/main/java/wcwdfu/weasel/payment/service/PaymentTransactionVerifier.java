package wcwdfu.weasel.payment.service;

import wcwdfu.weasel.payment.domain.PaymentTransaction;
import wcwdfu.weasel.payment.infra.PortOnePayment;

final class PaymentTransactionVerifier {

    private PaymentTransactionVerifier() {
    }

    static void verifyMatchesPortOnePayment(PaymentTransaction transaction, PortOnePayment payment) {
        if (transaction.getAmount() != payment.amount()) {
            throw new IllegalStateException("Payment amount does not match prepared transaction.");
        }
        if (!transaction.getCurrency().equals(payment.currency())) {
            throw new IllegalStateException("Payment currency does not match prepared transaction.");
        }
    }
}
