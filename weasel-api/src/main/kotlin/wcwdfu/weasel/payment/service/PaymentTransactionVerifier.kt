package wcwdfu.weasel.payment.service

import wcwdfu.weasel.payment.domain.PaymentTransaction
import wcwdfu.weasel.payment.infra.PortOnePayment

object PaymentTransactionVerifier {
    fun verifyMatchesPortOnePayment(transaction: PaymentTransaction, payment: PortOnePayment) {
        check(transaction.amount == payment.amount) { "Payment amount does not match prepared transaction." }
        check(transaction.currency == payment.currency) { "Payment currency does not match prepared transaction." }
    }
}
