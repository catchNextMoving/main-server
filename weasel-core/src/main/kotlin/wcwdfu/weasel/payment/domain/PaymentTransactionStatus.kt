package wcwdfu.weasel.payment.domain

enum class PaymentTransactionStatus {
    READY,
    PAID,
    FAILED,
    CANCELED,
    REFUNDED
}
