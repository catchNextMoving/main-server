package wcwdfu.weasel.payment.service

import wcwdfu.weasel.common.text.isJavaBlank

import wcwdfu.weasel.payment.infra.PaymentRefundRepository
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository
import wcwdfu.weasel.payment.infra.PortOnePaymentCancellation
import wcwdfu.weasel.payment.infra.PortOnePaymentClient
import wcwdfu.weasel.payment.infra.PortOnePayment

import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import wcwdfu.weasel.payment.api.request.RefundOneTimePaymentRequest
import wcwdfu.weasel.payment.api.response.RefundOneTimePaymentResponse
import wcwdfu.weasel.payment.domain.PaymentRefund
import wcwdfu.weasel.payment.domain.PaymentRefundStatus
import wcwdfu.weasel.payment.domain.PaymentTransaction
import wcwdfu.weasel.payment.infra.*
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import wcwdfu.weasel.user.credit.domain.UserCreditLedger
import wcwdfu.weasel.user.credit.domain.UserCreditLedgerType
import wcwdfu.weasel.user.credit.domain.UserCreditWallet
import wcwdfu.weasel.user.credit.infra.UserCreditLedgerRepository
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository
import wcwdfu.weasel.user.credit.lot.domain.UserCreditLot
import wcwdfu.weasel.user.credit.lot.infra.UserCreditLotRepository
import java.time.Duration
import java.time.Instant
import java.util.function.Supplier

@Service
class OneTimePaymentRefundService(
    private val portOnePaymentClient: PortOnePaymentClient,
    private val userAccountService: UserAccountService,
    private val paymentTransactionRepository: PaymentTransactionRepository,
    private val paymentRefundRepository: PaymentRefundRepository,
    private val walletRepository: UserCreditWalletRepository,
    private val ledgerRepository: UserCreditLedgerRepository,
    private val creditLotRepository: UserCreditLotRepository,
    private val transactionTemplate: TransactionTemplate
) {
    fun refund(googleSub: String?, request: RefundOneTimePaymentRequest): RefundOneTimePaymentResponse? {
        require(!(request.paymentId == null || request.paymentId.isJavaBlank())) { "paymentId is required." }
        val reason = reason(request)
        val candidate: RefundCandidate? =
            transactionTemplate.execute<RefundCandidate?>(TransactionCallback { status: TransactionStatus ->
                validateRefundable(
                    googleSub,
                    request.paymentId
                )
            })
        val cancellation = portOnePaymentClient.cancelPayment(
            request.paymentId,
            reason,
            candidate!!.amount
        )
        return transactionTemplate.execute<RefundOneTimePaymentResponse?>(TransactionCallback { status: TransactionStatus ->
            applyRefund(
                googleSub,
                request.paymentId,
                reason,
                cancellation
            )
        })
    }

    fun completeRequestedRefund(paymentId: String?, payment: PortOnePayment): Boolean {
        if (!payment.isCancelled) return false
        return true == transactionTemplate.execute<Boolean?>(TransactionCallback { status: TransactionStatus ->
            completeRequestedRefundInternal(
                paymentId,
                payment
            )
        })
    }

    private fun validateRefundable(googleSub: String?, paymentId: String?): RefundCandidate {
        val refundable = loadRefundablePayment(googleSub, paymentId)
        return RefundCandidate(refundable.transaction.amount)
    }

    private fun loadRefundablePayment(googleSub: String?, paymentId: String?): RefundablePayment {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Payment transaction not found.") })
        require(transaction.belongsTo(user)) { "Payment transaction does not belong to current user." }
        check(transaction.isPaid) { "Only paid payment can be refunded." }
        check(!paymentRefundRepository.existsByPaymentTransactionPaymentId(paymentId)) { "Payment refund already exists." }
        val paidAt = transaction.paidAt
        check(!(paidAt == null || paidAt.plus(REFUND_WINDOW).isBefore(Instant.now()))) { "Refund window has expired." }
        val lot = creditLotRepository.findByPaymentTransactionPaymentId(paymentId)
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("Credit lot not found for payment.") })
        check(lot.isUnused) { "Used token lot cannot be refunded." }
        val wallet = walletRepository.findByUserAccountId(user.id)
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("Credit wallet not found for user: " + user.id) })
        return RefundablePayment(user, transaction, lot, wallet)
    }

    private fun applyRefund(
        googleSub: String?,
        paymentId: String?,
        reason: String?,
        cancellation: PortOnePaymentCancellation
    ): RefundOneTimePaymentResponse {
        val refundable = loadRefundablePayment(googleSub, paymentId)
        val user = refundable.user
        val transaction = refundable.transaction
        val lot = refundable.lot
        val wallet = refundable.wallet

        val refund = PaymentRefund(transaction, reason)
        paymentRefundRepository.save<PaymentRefund>(refund)

        if (cancellation.isSucceeded) {
            refund.markSucceeded(cancellation.cancellationId, cancellation.cancelledAt)
            lot.markRefunded()
            wallet.subtractTokens(lot.originalAmount)
            transaction.markRefunded(cancellation.cancelledAt)
            ledgerRepository.save<UserCreditLedger>(
                UserCreditLedger(
                    user,
                    UserCreditLedgerType.REFUND,
                    -lot.originalAmount,
                    wallet.tokenBalance,
                    "PAYMENT_REFUND",
                    transaction.paymentId,
                    "ONE_TIME_TOKEN_REFUND"
                )
            )
        } else if (!cancellation.isRequested) {
            refund.markFailed(cancellation.cancellationId, cancellation.failureReason)
        }

        return RefundOneTimePaymentResponse(
            cancellation.isSucceeded || cancellation.isRequested,
            cancellation.isSucceeded,
            cancellation.status,
            transaction.paymentId,
            cancellation.cancellationId,
            refund.amount,
            refund.currency,
            wallet.tokenBalance,
            cancellation.failureReason
        )
    }

    private fun completeRequestedRefundInternal(paymentId: String?, payment: PortOnePayment): Boolean {
        val refund = paymentRefundRepository.findByPaymentTransactionPaymentId(paymentId)
            .orElse(null)
        if (refund == null) return false
        if (refund.status == PaymentRefundStatus.SUCCEEDED) return true
        if (refund.status != PaymentRefundStatus.REQUESTED) return false

        val transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Payment transaction not found.") })
        val lot = creditLotRepository.findByPaymentTransactionPaymentId(paymentId)
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("Credit lot not found for payment.") })
        val wallet = walletRepository.findByUserAccountId(transaction.getUserAccount().id)
            .orElseThrow<IllegalStateException>(Supplier {
                IllegalStateException(
                    "Credit wallet not found for user: " + transaction.getUserAccount().id
                )
            })

        check(lot.isUnused) { "Used token lot cannot be refunded." }

        refund.markSucceeded(payment.cancellationId, payment.cancelledAt)
        lot.markRefunded()
        wallet.subtractTokens(lot.originalAmount)
        transaction.markRefunded(payment.cancelledAt)
        ledgerRepository.save<UserCreditLedger>(
            UserCreditLedger(
                transaction.getUserAccount(),
                UserCreditLedgerType.REFUND,
                -lot.originalAmount,
                wallet.tokenBalance,
                "PAYMENT_REFUND",
                transaction.paymentId,
                "ONE_TIME_TOKEN_REFUND_ASYNC"
            )
        )
        return true
    }

    private fun reason(request: RefundOneTimePaymentRequest): String {
        if (request.reason == null || request.reason.isJavaBlank()) return "Customer requested one-time token refund."
        return request.reason
    }

    @kotlin.jvm.JvmRecord
    private data class RefundCandidate(
        val amount: Long
    )

    @kotlin.jvm.JvmRecord
    private data class RefundablePayment(
        val user: UserAccount?,
        val transaction: PaymentTransaction,
        val lot: UserCreditLot,
        val wallet: UserCreditWallet
    )

    companion object { private val REFUND_WINDOW: Duration = Duration.ofDays(7) }
}
