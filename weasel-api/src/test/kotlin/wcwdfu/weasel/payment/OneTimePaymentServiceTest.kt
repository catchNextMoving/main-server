package wcwdfu.weasel.payment

import java.util.Optional
import wcwdfu.weasel.payment.domain.PaymentAgreement
import wcwdfu.weasel.payment.domain.PaymentPhoneRequiredException
import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.domain.PaymentProductType
import wcwdfu.weasel.payment.domain.PaymentTransaction
import wcwdfu.weasel.payment.domain.PaymentTransactionStatus
import wcwdfu.weasel.payment.domain.PaymentTransactionType
import wcwdfu.weasel.payment.infra.PaymentAgreementRepository
import wcwdfu.weasel.payment.infra.PaymentProductRepository
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository
import wcwdfu.weasel.payment.infra.PortOnePayment
import wcwdfu.weasel.payment.infra.PortOnePaymentClient

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.stubbing.Answer
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import wcwdfu.weasel.payment.api.request.ConfirmOneTimePaymentRequest
import wcwdfu.weasel.payment.api.request.PrepareOneTimePaymentRequest
import wcwdfu.weasel.payment.config.PortOnePaymentProperties
import wcwdfu.weasel.payment.domain.*
import wcwdfu.weasel.payment.infra.*
import wcwdfu.weasel.payment.service.OneTimePaymentService
import wcwdfu.weasel.user.account.domain.InternationalPhoneNumber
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
class OneTimePaymentServiceTest {
    @Mock
    private lateinit var portOnePaymentClient: PortOnePaymentClient

    @Mock
    private lateinit var userAccountService: UserAccountService

    @Mock
    private lateinit var paymentProductRepository: PaymentProductRepository

    @Mock
    private lateinit var paymentTransactionRepository: PaymentTransactionRepository

    @Mock
    private lateinit var paymentAgreementRepository: PaymentAgreementRepository

    @Mock
    private lateinit var walletRepository: UserCreditWalletRepository

    @Mock
    private lateinit var ledgerRepository: UserCreditLedgerRepository

    @Mock
    private lateinit var creditLotRepository: UserCreditLotRepository

    @Mock
    private lateinit var transactionTemplate: TransactionTemplate

    @Test
    fun prepareCreatesReadyTransactionAfterAgreement() {
        val user = user(1L)
        val product = tokenProduct()
        val service = service()
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(paymentProductRepository.findByCode("token_500")).thenReturn(
            Optional.of<PaymentProduct>(product)
        )
        org.mockito.kotlin.whenever(
            paymentTransactionRepository.save<PaymentTransaction>(
                org.mockito.kotlin.any<PaymentTransaction>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val response = service.prepare(
            "google-sub",
            PrepareOneTimePaymentRequest("token_500", true, true, true)
        )

        Assertions.assertThat(response.storeId).isEqualTo("store-id")
        Assertions.assertThat(response.channelKey).isEqualTo("one-time-channel-key")
        Assertions.assertThat(response.paymentId).startsWith("payment-")
        Assertions.assertThat(response.amount).isEqualTo(4900L)
        Assertions.assertThat(response.currency).isEqualTo("KRW")
        Assertions.assertThat(response.tokenAmount).isEqualTo(500L)
        Assertions.assertThat(response.tokenExpiresInDays).isEqualTo(365)
        Assertions.assertThat(response.customer!!.fullName).isEqualTo("User")
        Assertions.assertThat(response.customer.phoneNumber).isEqualTo("+821012345678")
        Assertions.assertThat(response.customer.email).isEqualTo("user@example.com")

        val transactionCaptor =
            org.mockito.kotlin.argumentCaptor<PaymentTransaction>()
        Mockito.verify<PaymentTransactionRepository>(paymentTransactionRepository)
            .save<PaymentTransaction>(transactionCaptor.capture())
        Assertions.assertThat<PaymentTransactionStatus?>(transactionCaptor.lastValue.status).isEqualTo(
            PaymentTransactionStatus.READY
        )
        Assertions.assertThat(transactionCaptor.lastValue.belongsTo(user)).isTrue()
        Mockito.verify<PaymentAgreementRepository>(paymentAgreementRepository).save<PaymentAgreement>(
            org.mockito.kotlin.any<PaymentAgreement>()
        )
    }

    @Test
    fun prepareRejectsNullAgreementValues() {
        val service = service()

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.prepare(
                "google-sub",
                PrepareOneTimePaymentRequest("token_500", null, true, true)
            )
        })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("agreements")
        Mockito.verify<PaymentTransactionRepository>(paymentTransactionRepository, Mockito.never())
            .save<PaymentTransaction>(
                org.mockito.kotlin.any<PaymentTransaction>()
            )
    }

    @Test
    fun prepareRejectsUserWithoutPaymentContactPhone() {
        val service = service()
        val user = user(1L)
        user.updateContactPhone(null)
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.prepare(
                "google-sub",
                PrepareOneTimePaymentRequest("token_500", true, true, true)
            )
        })
            .isInstanceOf(PaymentPhoneRequiredException::class.java)
            .hasMessageContaining("contact phone number")
        Mockito.verify<PaymentTransactionRepository>(paymentTransactionRepository, Mockito.never())
            .save<PaymentTransaction>(
                org.mockito.kotlin.any<PaymentTransaction>()
            )
    }

    @Test
    fun confirmGrantsTokenLotOnlyAfterPortOnePaidVerification() {
        val user = user(1L)
        val wallet = UserCreditWallet(0L)
        val transaction = transaction(user)
        val paidAt = Instant.parse("2026-06-04T00:00:00Z")
        val service = service()
        org.mockito.kotlin.whenever(portOnePaymentClient.getPayment("payment-1"))
            .thenReturn(PortOnePayment("payment-1", "PAID", 4900L, "KRW", paidAt, null, null))
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(walletRepository.findByUserAccountId(1L))
            .thenReturn(Optional.of<UserCreditWallet>(wallet))
        org.mockito.kotlin.whenever(paymentTransactionRepository.findByPaymentId("payment-1"))
            .thenReturn(
                Optional.of<PaymentTransaction>(transaction)
            )
        executeTransactions()

        val response = service.confirm(
            "google-sub",
            ConfirmOneTimePaymentRequest("payment-1")
        )

        Assertions.assertThat(response!!.paid).isTrue()
        Assertions.assertThat(response.tokenGranted).isTrue()
        Assertions.assertThat(response.tokenBalance).isEqualTo(500L)
        Assertions.assertThat(response.grantedTokenAmount).isEqualTo(500L)
        Assertions.assertThat(response.tokenExpiresAt).isEqualTo(paidAt.plusSeconds(365L * 24L * 60L * 60L))
        Assertions.assertThat<PaymentTransactionStatus?>(transaction.status)
            .isEqualTo(PaymentTransactionStatus.PAID)
        Assertions.assertThat(wallet.tokenBalance).isEqualTo(500L)
        Mockito.verify<UserCreditLotRepository>(creditLotRepository).save<UserCreditLot>(
            org.mockito.kotlin.any<UserCreditLot>()
        )
        Mockito.verify<UserCreditLedgerRepository>(ledgerRepository).save<UserCreditLedger>(
            org.mockito.kotlin.any<UserCreditLedger>()
        )
    }

    @Test
    fun confirmDoesNotGrantTokensAgainForAlreadyPaidTransaction() {
        val user = user(1L)
        val wallet = UserCreditWallet(500L)
        val transaction = transaction(user)
        val paidAt = Instant.parse("2026-06-04T00:00:00Z")
        transaction.markPaid(paidAt)
        val lot = UserCreditLot(user, transaction, 500L, paidAt.plusSeconds(365L * 24L * 60L * 60L))
        val service = service()
        org.mockito.kotlin.whenever(portOnePaymentClient.getPayment("payment-1"))
            .thenReturn(PortOnePayment("payment-1", "PAID", 4900L, "KRW", paidAt, null, null))
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(walletRepository.findByUserAccountId(1L))
            .thenReturn(Optional.of<UserCreditWallet>(wallet))
        org.mockito.kotlin.whenever(paymentTransactionRepository.findByPaymentId("payment-1"))
            .thenReturn(
                Optional.of<PaymentTransaction>(transaction)
            )
        org.mockito.kotlin.whenever(creditLotRepository.findByPaymentTransactionPaymentId("payment-1"))
            .thenReturn(
                Optional.of<UserCreditLot>(lot)
            )
        executeTransactions()

        val response = service.confirm(
            "google-sub",
            ConfirmOneTimePaymentRequest("payment-1")
        )

        Assertions.assertThat(response!!.paid).isTrue()
        Assertions.assertThat(response.tokenGranted).isFalse()
        Assertions.assertThat(response.tokenBalance).isEqualTo(500L)
        Mockito.verify<UserCreditLotRepository>(creditLotRepository, Mockito.never()).save<UserCreditLot>(
            org.mockito.kotlin.any<UserCreditLot>()
        )
        Mockito.verify<UserCreditLedgerRepository>(ledgerRepository, Mockito.never()).save<UserCreditLedger>(
            org.mockito.kotlin.any<UserCreditLedger>()
        )
    }

    @Test
    fun confirmRejectsDifferentAmount() {
        val user = user(1L)
        val wallet = UserCreditWallet(0L)
        val transaction = transaction(user)
        val service = service()
        org.mockito.kotlin.whenever(portOnePaymentClient.getPayment("payment-1"))
            .thenReturn(PortOnePayment("payment-1", "PAID", 1000L, "KRW", Instant.now(), null, null))
        org.mockito.kotlin.whenever(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user)
        org.mockito.kotlin.whenever(walletRepository.findByUserAccountId(1L))
            .thenReturn(Optional.of<UserCreditWallet>(wallet))
        org.mockito.kotlin.whenever(paymentTransactionRepository.findByPaymentId("payment-1"))
            .thenReturn(
                Optional.of<PaymentTransaction>(transaction)
            )
        executeTransactions()

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.confirm(
                "google-sub",
                ConfirmOneTimePaymentRequest("payment-1")
            )
        })
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("amount")
        Mockito.verify<UserCreditLotRepository>(creditLotRepository, Mockito.never()).save<UserCreditLot>(
            org.mockito.kotlin.any<UserCreditLot>()
        )
        Mockito.verify<UserCreditLedgerRepository>(ledgerRepository, Mockito.never()).save<UserCreditLedger>(
            org.mockito.kotlin.any<UserCreditLedger>()
        )
    }

    private fun service(): OneTimePaymentService {
        return OneTimePaymentService(
            PortOnePaymentProperties("api-secret", "store-id", "one-time-channel-key", "billing-channel-key"),
            portOnePaymentClient,
            userAccountService,
            paymentProductRepository,
            paymentTransactionRepository,
            paymentAgreementRepository,
            walletRepository,
            ledgerRepository,
            creditLotRepository,
            transactionTemplate
        )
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

    private fun transaction(user: UserAccount?): PaymentTransaction {
        return PaymentTransaction(
            user!!,
            tokenProduct(),
            "payment-1",
            PaymentTransactionType.ONE_TIME,
            "PORTONE",
            "one-time-channel-key",
            "500 tokens"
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
        user.updateContactPhone(InternationalPhoneNumber.parse("+821012345678"))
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
