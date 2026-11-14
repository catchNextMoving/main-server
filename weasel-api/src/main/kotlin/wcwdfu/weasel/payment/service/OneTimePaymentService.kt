package wcwdfu.weasel.payment.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.UUID
import wcwdfu.weasel.payment.domain.PaymentAgreement
import wcwdfu.weasel.payment.domain.PaymentAgreementType
import wcwdfu.weasel.payment.domain.PaymentProduct
import wcwdfu.weasel.payment.domain.PaymentTransaction
import wcwdfu.weasel.payment.domain.PaymentTransactionType
import wcwdfu.weasel.payment.infra.PaymentAgreementRepository
import wcwdfu.weasel.payment.infra.PaymentProductRepository
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository
import wcwdfu.weasel.payment.infra.PortOnePayment
import wcwdfu.weasel.payment.infra.PortOnePaymentClient
import wcwdfu.weasel.payment.domain.PaymentCustomer

import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import wcwdfu.weasel.payment.api.request.ConfirmOneTimePaymentRequest
import wcwdfu.weasel.payment.api.request.PrepareOneTimePaymentRequest
import wcwdfu.weasel.payment.api.response.ConfirmOneTimePaymentResponse
import wcwdfu.weasel.payment.api.response.PaymentCustomerResponse
import wcwdfu.weasel.payment.api.response.PrepareOneTimePaymentResponse
import wcwdfu.weasel.payment.config.PortOnePaymentProperties
import wcwdfu.weasel.payment.domain.*
import wcwdfu.weasel.payment.infra.*
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import wcwdfu.weasel.user.credit.domain.UserCreditLedger
import wcwdfu.weasel.user.credit.domain.UserCreditLedgerType
import wcwdfu.weasel.user.credit.infra.UserCreditLedgerRepository
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository
import wcwdfu.weasel.user.credit.lot.domain.UserCreditLot
import wcwdfu.weasel.user.credit.lot.infra.UserCreditLotRepository
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.function.Predicate
import java.util.function.Supplier

@Service
class OneTimePaymentService(
    private val portOnePaymentProperties: PortOnePaymentProperties,
    private val portOnePaymentClient: PortOnePaymentClient,
    private val userAccountService: UserAccountService,
    private val paymentProductRepository: PaymentProductRepository,
    private val paymentTransactionRepository: PaymentTransactionRepository,
    private val paymentAgreementRepository: PaymentAgreementRepository,
    private val walletRepository: UserCreditWalletRepository,
    private val ledgerRepository: UserCreditLedgerRepository,
    private val creditLotRepository: UserCreditLotRepository,
    private val transactionTemplate: TransactionTemplate
) {
    @Transactional
    fun prepare(googleSub: String?, request: PrepareOneTimePaymentRequest): PrepareOneTimePaymentResponse {
        portOnePaymentProperties.validateReady()
        validateOneTimeAgreements(request)

        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val customer: PaymentCustomer = PaymentCustomer.Companion.from(user)
        val product = paymentProductRepository.findByCode(productCode(request))
            .filter(Predicate { obj: PaymentProduct -> obj.isOneTimeTokenProduct })
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("One-time token product not found.") })

        val paymentId = "payment-" + UUID.randomUUID()
        val orderName = product.name
        val transaction: PaymentTransaction = paymentTransactionRepository.save<PaymentTransaction>(
            wcwdfu.weasel.payment.domain.PaymentTransaction(
                user,
                product,
                paymentId,
                wcwdfu.weasel.payment.domain.PaymentTransactionType.ONE_TIME,
                OneTimePaymentService.Companion.PROVIDER_PORTONE,
                portOnePaymentProperties.oneTimePaymentChannelKey(),
                orderName
            )
        )
        paymentAgreementRepository.save<PaymentAgreement>(
            PaymentAgreement(
                user,
                transaction,
                PaymentAgreementType.ONE_TIME_TOKEN_PURCHASE,
                TERMS_VERSION,
                request.tokenExpirationAgreed!!,
                request.refundPolicyAgreed!!,
                request.immediateSupplyAgreed!!
            )
        )

        return PrepareOneTimePaymentResponse(
            portOnePaymentProperties.storeId(),
            portOnePaymentProperties.oneTimePaymentChannelKey(),
            paymentId,
            orderName,
            product.priceAmount,
            product.currency,
            product.code,
            product.tokenAmount!!,
            TOKEN_EXPIRES_IN_DAYS,
            PaymentCustomerResponse.from(customer)
        )
    }

    fun confirm(googleSub: String?, request: ConfirmOneTimePaymentRequest): ConfirmOneTimePaymentResponse? {
        require(!(request.paymentId == null || request.paymentId.isJavaBlank())) { "paymentId is required." }
        val payment = portOnePaymentClient.getPayment(request.paymentId)
        return transactionTemplate.execute<ConfirmOneTimePaymentResponse?>(TransactionCallback { status: TransactionStatus ->
            confirmPayment(
                userAccountService.getByGoogleSubOrThrow(googleSub),
                request.paymentId,
                payment
            )
        })
    }

    fun confirmPreparedPayment(paymentId: String?, payment: PortOnePayment): ConfirmOneTimePaymentResponse? {
        require(!(paymentId == null || paymentId.isJavaBlank())) { "paymentId is required." }
        return transactionTemplate.execute<ConfirmOneTimePaymentResponse?>(TransactionCallback { status: TransactionStatus ->
            confirmPayment(
                null,
                paymentId,
                payment
            )
        })
    }

    private fun confirmPayment(
        expectedUser: UserAccount?,
        paymentId: String?,
        payment: PortOnePayment
    ): ConfirmOneTimePaymentResponse {
        val transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Prepared payment transaction not found.") })

        val user = transaction.getUserAccount()
        require(!(expectedUser != null && !transaction.belongsTo(expectedUser))) { "Payment transaction does not belong to current user." }
        val wallet = walletRepository.findByUserAccountId(user.id)
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("Credit wallet not found for user: " + user.id) })
        if (transaction.isPaid) {
            val lot = creditLotRepository.findByPaymentTransactionPaymentId(paymentId)
                .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("Paid payment does not have a credit lot.") })
            return ConfirmOneTimePaymentResponse(
                true,
                false,
                paymentId,
                wallet.tokenBalance,
                lot.originalAmount,
                lot.expiresAt
            )
        }
        PaymentTransactionVerifier.verifyMatchesPortOnePayment(transaction, payment)
        if (!payment.isPaid) {
            transaction.markFailed("PortOne payment status is " + payment.status + ".")
            return ConfirmOneTimePaymentResponse(false, false, paymentId, wallet.tokenBalance, 0L, null)
        }

        val paidAt = if (payment.paidAt == null) Instant.now() else payment.paidAt
        val expiresAt = paidAt.plus(TOKEN_EXPIRATION)
        val tokenAmount = transaction.product!!.tokenAmount

        transaction.markPaid(paidAt)
        wallet.addTokens(tokenAmount!!)
        creditLotRepository.save<UserCreditLot>(UserCreditLot(user, transaction, tokenAmount, expiresAt))
        ledgerRepository.save<UserCreditLedger>(
            UserCreditLedger(
                user,
                UserCreditLedgerType.PURCHASE_CREDIT,
                tokenAmount,
                wallet.tokenBalance,
                "PAYMENT",
                paymentId,
                "ONE_TIME_TOKEN_PURCHASE"
            )
        )

        return ConfirmOneTimePaymentResponse(
            true,
            true,
            paymentId,
            wallet.tokenBalance,
            tokenAmount,
            expiresAt
        )
    }

    private fun validateOneTimeAgreements(request: PrepareOneTimePaymentRequest) {
        require(!((true != request.tokenExpirationAgreed) || (true != request.refundPolicyAgreed) || (true != request.immediateSupplyAgreed))) { "All one-time payment agreements are required." }
    }

    private fun productCode(request: PrepareOneTimePaymentRequest): String {
        if (request.productCode == null || request.productCode.isJavaBlank()) return DEFAULT_TOKEN_PRODUCT_CODE
        return request.productCode
    }

    companion object {
        private const val PROVIDER_PORTONE = "PORTONE"
        private const val DEFAULT_TOKEN_PRODUCT_CODE = "token_500"
        private const val TERMS_VERSION = "payment-terms-2026-06-04"
        private const val TOKEN_EXPIRES_IN_DAYS = 365
        private val TOKEN_EXPIRATION: Duration = Duration.ofDays(TOKEN_EXPIRES_IN_DAYS.toLong())
    }
}
