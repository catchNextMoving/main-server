package wcwdfu.weasel.payment

import java.util.Optional
import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.domain.PaymentProductType
import wcwdfu.weasel.payment.domain.PaymentRefund
import wcwdfu.weasel.payment.domain.PaymentRefundStatus
import wcwdfu.weasel.payment.domain.PaymentTransaction
import wcwdfu.weasel.payment.domain.PaymentTransactionStatus
import wcwdfu.weasel.payment.domain.PaymentTransactionType
import wcwdfu.weasel.payment.infra.PaymentRefundRepository
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository
import wcwdfu.weasel.payment.infra.PortOnePaymentCancellation
import wcwdfu.weasel.payment.infra.PortOnePaymentClient
import wcwdfu.weasel.payment.infra.PortOnePayment

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.ArgumentMatchers
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.stubbing.Answer
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import wcwdfu.weasel.payment.api.request.RefundOneTimePaymentRequest
import wcwdfu.weasel.payment.domain.*
import wcwdfu.weasel.payment.infra.*
import wcwdfu.weasel.payment.service.OneTimePaymentRefundService
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import wcwdfu.weasel.user.credit.domain.UserCreditLedger
import wcwdfu.weasel.user.credit.domain.UserCreditWallet
import wcwdfu.weasel.user.credit.infra.UserCreditLedgerRepository
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository
import wcwdfu.weasel.user.credit.lot.domain.UserCreditLot
import wcwdfu.weasel.user.credit.lot.infra.UserCreditLotRepository
import java.time.Instant
import java.util.*

@ExtendWith(MockitoExtension::class)
class OneTimePaymentRefundServiceTest {
    @Mock
    private lateinit var portOnePaymentClient: PortOnePaymentClient

    @Mock
    private lateinit var userAccountService: UserAccountService

    @Mock
    private lateinit var paymentTransactionRepository: PaymentTransactionRepository

    @Mock
    private lateinit var paymentRefundRepository: PaymentRefundRepository

    @Mock
    private lateinit var walletRepository: UserCreditWalletRepository

    @Mock
    private lateinit var ledgerRepository: UserCreditLedgerRepository

    @Mock
    private lateinit var creditLotRepository: UserCreditLotRepository

    @Mock
    private lateinit var transactionTemplate: TransactionTemplate

    @Test
    fun refundSubtractsUnusedTokenLotAfterPortOneCancelSucceeds() {
        val user = user(1L)
        val wallet = UserCreditWallet(500L)
        val transaction = paidTransaction(user, Instant.now())
        val lot = UserCreditLot(user, transaction, 500L, Instant.now().plusSeconds(365L * 86400L))
        val service = service()
        mockRefundableState(user, transaction, lot, wallet)
        org.mockito.kotlin.whenever(
            portOnePaymentClient.cancelPayment(
                "payment-1",
                "refund reason",
                4900L
            )
        )
            .thenReturn(
                PortOnePaymentCancellation(
                    "cancel-1",
                    "SUCCEEDED",
                    Instant.parse("2026-06-09T00:00:00Z"),
                    null
                )
            )
        org.mockito.kotlin.whenever(
            paymentRefundRepository.save<PaymentRefund>(
                org.mockito.kotlin.any<PaymentRefund>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        executeTransactions()

        val response = service.refund(
            "google-sub",
            RefundOneTimePaymentRequest("payment-1", "refund reason")
        )

        Assertions.assertThat(response!!.refundRequested).isTrue()
        Assertions.assertThat(response.refundSucceeded).isTrue()
        Assertions.assertThat(response.cancellationId).isEqualTo("cancel-1")
        Assertions.assertThat(response.refundedAmount).isEqualTo(4900L)
        Assertions.assertThat(response.tokenBalance).isZero()
        Assertions.assertThat(wallet.tokenBalance).isZero()
        Assertions.assertThat(lot.remainingAmount).isZero()
        Assertions.assertThat<PaymentTransactionStatus?>(transaction.status)
            .isEqualTo(PaymentTransactionStatus.REFUNDED)
        Mockito.verify<UserCreditLedgerRepository>(ledgerRepository).save<UserCreditLedger>(
            org.mockito.kotlin.any<UserCreditLedger>()
        )
    }

    @Test
    fun refundRejectsUsedTokenLotBeforeCallingPortOne() {
        val user = user(1L)
        val wallet = UserCreditWallet(200L)
        val transaction = paidTransaction(user, Instant.now())
        val lot = UserCreditLot(user, transaction, 500L, Instant.now().plusSeconds(365L * 86400L))
        ReflectionTestUtils.setField(lot, "remainingAmount", 200L)
        val service = service()
        mockRefundableState(user, transaction, lot, wallet)
        executeTransactions()

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.refund(
                "google-sub",
                RefundOneTimePaymentRequest("payment-1", "refund reason")
            )
        })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Used token lot")
        Mockito.verify<PortOnePaymentClient>(portOnePaymentClient, Mockito.never())
            .cancelPayment(org.mockito.kotlin.anyOrNull<String>(), org.mockito.kotlin.anyOrNull<String>(), ArgumentMatchers.anyLong())
        Mockito.verify<UserCreditLedgerRepository>(ledgerRepository, Mockito.never()).save<UserCreditLedger>(
            org.mockito.kotlin.any<UserCreditLedger>()
        )
    }

    @Test
    fun refundRequestedDoesNotSubtractTokensUntilCancelSucceeds() {
        val user = user(1L)
        val wallet = UserCreditWallet(500L)
        val transaction = paidTransaction(user, Instant.now())
        val lot = UserCreditLot(user, transaction, 500L, Instant.now().plusSeconds(365L * 86400L))
        val service = service()
        mockRefundableState(user, transaction, lot, wallet)
        org.mockito.kotlin.whenever(
            portOnePaymentClient.cancelPayment(
                "payment-1",
                "refund reason",
                4900L
            )
        )
            .thenReturn(PortOnePaymentCancellation("cancel-1", "REQUESTED", null, null))
        org.mockito.kotlin.whenever(
            paymentRefundRepository.save<PaymentRefund>(
                org.mockito.kotlin.any<PaymentRefund>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        executeTransactions()

        val response = service.refund(
            "google-sub",
            RefundOneTimePaymentRequest("payment-1", "refund reason")
        )

        Assertions.assertThat(response!!.refundRequested).isTrue()
        Assertions.assertThat(response.refundSucceeded).isFalse()
        Assertions.assertThat(response.tokenBalance).isEqualTo(500L)
        Assertions.assertThat(wallet.tokenBalance).isEqualTo(500L)
        Assertions.assertThat(lot.remainingAmount).isEqualTo(500L)
        Assertions.assertThat<PaymentTransactionStatus?>(transaction.status)
            .isEqualTo(PaymentTransactionStatus.PAID)
        Mockito.verify<UserCreditLedgerRepository>(ledgerRepository, Mockito.never()).save<UserCreditLedger>(
            org.mockito.kotlin.any<UserCreditLedger>()
        )
    }

    @Test
    fun completeRequestedRefundSubtractsTokensAfterCancelWebhook() {
        val user = user(1L)
        val wallet = UserCreditWallet(500L)
        val transaction = paidTransaction(user, Instant.now())
        val lot = UserCreditLot(user, transaction, 500L, Instant.now().plusSeconds(365L * 86400L))
        val refund = PaymentRefund(transaction, "refund reason")
        val service = service()
        org.mockito.kotlin.whenever(paymentRefundRepository.findByPaymentTransactionPaymentId("payment-1"))
            .thenReturn(
                Optional.of<PaymentRefund>(refund)
            )
        org.mockito.kotlin.whenever(paymentTransactionRepository.findByPaymentId("payment-1"))
            .thenReturn(
                Optional.of<PaymentTransaction>(transaction)
            )
        org.mockito.kotlin.whenever(creditLotRepository.findByPaymentTransactionPaymentId("payment-1"))
            .thenReturn(
                Optional.of<UserCreditLot>(lot)
            )
        org.mockito.kotlin.whenever(walletRepository.findByUserAccountId(1L))
            .thenReturn(Optional.of<UserCreditWallet>(wallet))
        executeTransactions()

        val completed = service.completeRequestedRefund(
            "payment-1",
            PortOnePayment(
                "payment-1",
                "CANCELED",
                4900L,
                "KRW",
                transaction.paidAt,
                "cancel-1",
                Instant.parse("2026-06-09T00:00:00Z")
            )
        )

        Assertions.assertThat(completed).isTrue()
        Assertions.assertThat<PaymentRefundStatus?>(refund.status).isEqualTo(PaymentRefundStatus.SUCCEEDED)
        Assertions.assertThat(refund.cancellationId).isEqualTo("cancel-1")
        Assertions.assertThat(wallet.tokenBalance).isZero()
        Assertions.assertThat(lot.remainingAmount).isZero()
        Assertions.assertThat<PaymentTransactionStatus?>(transaction.status)
            .isEqualTo(PaymentTransactionStatus.REFUNDED)
        Mockito.verify<UserCreditLedgerRepository>(ledgerRepository).save<UserCreditLedger>(
            org.mockito.kotlin.any<UserCreditLedger>()
        )
    }

    private fun mockRefundableState(
        user: UserAccount?,
        transaction: PaymentTransaction,
        lot: UserCreditLot,
        wallet: UserCreditWallet
    ) {
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(paymentTransactionRepository.findByPaymentId("payment-1"))
            .thenReturn(
                Optional.of<PaymentTransaction>(transaction)
            )
        org.mockito.kotlin.whenever(paymentRefundRepository.existsByPaymentTransactionPaymentId("payment-1"))
            .thenReturn(false)
        org.mockito.kotlin.whenever(creditLotRepository.findByPaymentTransactionPaymentId("payment-1"))
            .thenReturn(
                Optional.of<UserCreditLot>(lot)
            )
        Mockito.lenient().`when`<Optional<UserCreditWallet>?>(walletRepository.findByUserAccountId(1L)).thenReturn(
            Optional.of<UserCreditWallet>(wallet)
        )
    }

    private fun service(): OneTimePaymentRefundService {
        return OneTimePaymentRefundService(
            portOnePaymentClient,
            userAccountService,
            paymentTransactionRepository,
            paymentRefundRepository,
            walletRepository,
            ledgerRepository,
            creditLotRepository,
            transactionTemplate
        )
    }

    private fun paidTransaction(user: UserAccount?, paidAt: Instant?): PaymentTransaction {
        val transaction = PaymentTransaction(
            user!!,
            tokenProduct(),
            "payment-1",
            PaymentTransactionType.ONE_TIME,
            "PORTONE",
            "one-time-channel-key",
            "500 tokens"
        )
        transaction.markPaid(paidAt)
        return transaction
    }

    private fun tokenProduct(): PaymentProduct {
        return PaymentProduct(
            "token_500",
            "500 tokens",
            PaymentProductType.ONE_TIME_TOKEN,
            4900L,
            "KRW",
            500L,
            null,
            null,
            null,
            true
        )
    }

    private fun user(id: Long?): UserAccount {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        )
        ReflectionTestUtils.setField(user, "id", id)
        return user
    }

    private fun executeTransactions() {
        org.mockito.kotlin.whenever(transactionTemplate.execute<Any?>(org.mockito.kotlin.anyOrNull<TransactionCallback<Any?>>()))
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val callback = invocation.getArgument<TransactionCallback<*>?>(0)
                callback.doInTransaction(SimpleTransactionStatus())
            })
    }
}
