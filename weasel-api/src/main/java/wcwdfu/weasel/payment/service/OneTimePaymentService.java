package wcwdfu.weasel.payment.service;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.user.credit.domain.UserCreditLedger;
import wcwdfu.weasel.user.credit.domain.UserCreditLedgerType;
import wcwdfu.weasel.user.credit.domain.UserCreditWallet;
import wcwdfu.weasel.user.credit.infra.UserCreditLedgerRepository;
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository;
import wcwdfu.weasel.user.credit.lot.domain.UserCreditLot;
import wcwdfu.weasel.user.credit.lot.infra.UserCreditLotRepository;
import wcwdfu.weasel.payment.api.request.ConfirmOneTimePaymentRequest;
import wcwdfu.weasel.payment.api.request.PrepareOneTimePaymentRequest;
import wcwdfu.weasel.payment.api.response.ConfirmOneTimePaymentResponse;
import wcwdfu.weasel.payment.api.response.PrepareOneTimePaymentResponse;
import wcwdfu.weasel.payment.config.PortOnePaymentProperties;
import wcwdfu.weasel.payment.domain.PaymentAgreement;
import wcwdfu.weasel.payment.domain.PaymentAgreementType;
import wcwdfu.weasel.payment.domain.PaymentProduct;
import wcwdfu.weasel.payment.domain.PaymentTransaction;
import wcwdfu.weasel.payment.domain.PaymentTransactionStatus;
import wcwdfu.weasel.payment.domain.PaymentTransactionType;
import wcwdfu.weasel.payment.infra.PaymentAgreementRepository;
import wcwdfu.weasel.payment.infra.PaymentProductRepository;
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository;
import wcwdfu.weasel.payment.infra.PortOnePayment;
import wcwdfu.weasel.payment.infra.PortOnePaymentClient;

@Service
public class OneTimePaymentService {

    private static final String PROVIDER_PORTONE = "PORTONE";
    private static final String DEFAULT_TOKEN_PRODUCT_CODE = "token_500";
    private static final String TERMS_VERSION = "payment-terms-2026-06-04";
    private static final int TOKEN_EXPIRES_IN_DAYS = 365;
    private static final Duration TOKEN_EXPIRATION = Duration.ofDays(TOKEN_EXPIRES_IN_DAYS);

    private final PortOnePaymentProperties portOnePaymentProperties;
    private final PortOnePaymentClient portOnePaymentClient;
    private final UserAccountService userAccountService;
    private final PaymentProductRepository paymentProductRepository;
    private final PaymentTransactionRepository paymentTransactionRepository;
    private final PaymentAgreementRepository paymentAgreementRepository;
    private final UserCreditWalletRepository walletRepository;
    private final UserCreditLedgerRepository ledgerRepository;
    private final UserCreditLotRepository creditLotRepository;
    private final TransactionTemplate transactionTemplate;

    public OneTimePaymentService(
        PortOnePaymentProperties portOnePaymentProperties,
        PortOnePaymentClient portOnePaymentClient,
        UserAccountService userAccountService,
        PaymentProductRepository paymentProductRepository,
        PaymentTransactionRepository paymentTransactionRepository,
        PaymentAgreementRepository paymentAgreementRepository,
        UserCreditWalletRepository walletRepository,
        UserCreditLedgerRepository ledgerRepository,
        UserCreditLotRepository creditLotRepository,
        TransactionTemplate transactionTemplate
    ) {
        this.portOnePaymentProperties = portOnePaymentProperties;
        this.portOnePaymentClient = portOnePaymentClient;
        this.userAccountService = userAccountService;
        this.paymentProductRepository = paymentProductRepository;
        this.paymentTransactionRepository = paymentTransactionRepository;
        this.paymentAgreementRepository = paymentAgreementRepository;
        this.walletRepository = walletRepository;
        this.ledgerRepository = ledgerRepository;
        this.creditLotRepository = creditLotRepository;
        this.transactionTemplate = transactionTemplate;
    }

    @Transactional
    public PrepareOneTimePaymentResponse prepare(String googleSub, PrepareOneTimePaymentRequest request) {
        portOnePaymentProperties.validateReady();
        validateOneTimeAgreements(request);

        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        PaymentProduct product = paymentProductRepository.findByCode(productCode(request))
            .filter(PaymentProduct::isOneTimeTokenProduct)
            .orElseThrow(() -> new IllegalArgumentException("One-time token product not found."));

        String paymentId = "payment-" + UUID.randomUUID();
        String orderName = product.getName();
        PaymentTransaction transaction = paymentTransactionRepository.save(new PaymentTransaction(
            user,
            product,
            paymentId,
            PaymentTransactionType.ONE_TIME,
            PROVIDER_PORTONE,
            portOnePaymentProperties.paymentChannelKey(),
            orderName
        ));
        paymentAgreementRepository.save(new PaymentAgreement(
            user,
            transaction,
            PaymentAgreementType.ONE_TIME_TOKEN_PURCHASE,
            TERMS_VERSION,
            request.tokenExpirationAgreed(),
            request.refundPolicyAgreed(),
            request.immediateSupplyAgreed()
        ));

        return new PrepareOneTimePaymentResponse(
            portOnePaymentProperties.storeId(),
            portOnePaymentProperties.paymentChannelKey(),
            paymentId,
            orderName,
            product.getPriceAmount(),
            product.getCurrency(),
            product.getCode(),
            product.getTokenAmount(),
            TOKEN_EXPIRES_IN_DAYS
        );
    }

    public ConfirmOneTimePaymentResponse confirm(String googleSub, ConfirmOneTimePaymentRequest request) {
        if (request.paymentId() == null || request.paymentId().isBlank()) {
            throw new IllegalArgumentException("paymentId is required.");
        }
        PortOnePayment payment = portOnePaymentClient.getPayment(request.paymentId());
        return transactionTemplate.execute(status -> confirmPayment(
            userAccountService.getByGoogleSubOrThrow(googleSub),
            request.paymentId(),
            payment
        ));
    }

    public ConfirmOneTimePaymentResponse confirmPreparedPayment(String paymentId, PortOnePayment payment) {
        if (paymentId == null || paymentId.isBlank()) {
            throw new IllegalArgumentException("paymentId is required.");
        }
        return transactionTemplate.execute(status -> confirmPayment(null, paymentId, payment));
    }

    private ConfirmOneTimePaymentResponse confirmPayment(
        UserAccount expectedUser,
        String paymentId,
        PortOnePayment payment
    ) {
        PaymentTransaction transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow(() -> new IllegalArgumentException("Prepared payment transaction not found."));

        UserAccount user = transaction.getUserAccount();
        if (expectedUser != null && !transaction.belongsTo(expectedUser)) {
            throw new IllegalArgumentException("Payment transaction does not belong to current user.");
        }
        UserCreditWallet wallet = walletRepository.findByUserAccountId(user.getId())
            .orElseThrow(() -> new IllegalStateException("Credit wallet not found for user: " + user.getId()));
        if (transaction.isPaid()) {
            UserCreditLot lot = creditLotRepository.findByPaymentTransactionPaymentId(paymentId)
                .orElseThrow(() -> new IllegalStateException("Paid payment does not have a credit lot."));
            return new ConfirmOneTimePaymentResponse(
                true,
                false,
                paymentId,
                wallet.getTokenBalance(),
                lot.getOriginalAmount(),
                lot.getExpiresAt()
            );
        }
        validatePaymentMatchesTransaction(transaction, payment);
        if (!payment.isPaid()) {
            transaction.markFailed("PortOne payment status is " + payment.status() + ".");
            return new ConfirmOneTimePaymentResponse(false, false, paymentId, wallet.getTokenBalance(), 0L, null);
        }

        Instant paidAt = payment.paidAt() == null ? Instant.now() : payment.paidAt();
        Instant expiresAt = paidAt.plus(TOKEN_EXPIRATION);
        long tokenAmount = transaction.getProduct().getTokenAmount();

        transaction.markPaid(paidAt);
        wallet.addTokens(tokenAmount);
        creditLotRepository.save(new UserCreditLot(user, transaction, tokenAmount, expiresAt));
        ledgerRepository.save(new UserCreditLedger(
            user,
            UserCreditLedgerType.PURCHASE_CREDIT,
            tokenAmount,
            wallet.getTokenBalance(),
            "PAYMENT",
            paymentId,
            "ONE_TIME_TOKEN_PURCHASE"
        ));

        return new ConfirmOneTimePaymentResponse(
            true,
            true,
            paymentId,
            wallet.getTokenBalance(),
            tokenAmount,
            expiresAt
        );
    }

    private void validatePaymentMatchesTransaction(PaymentTransaction transaction, PortOnePayment payment) {
        if (transaction.getAmount() != payment.amount()) {
            throw new IllegalStateException("Payment amount does not match prepared transaction.");
        }
        if (!transaction.getCurrency().equals(payment.currency())) {
            throw new IllegalStateException("Payment currency does not match prepared transaction.");
        }
    }

    private void validateOneTimeAgreements(PrepareOneTimePaymentRequest request) {
        if (!request.tokenExpirationAgreed() || !request.refundPolicyAgreed() || !request.immediateSupplyAgreed()) {
            throw new IllegalArgumentException("All one-time payment agreements are required.");
        }
    }

    private String productCode(PrepareOneTimePaymentRequest request) {
        if (request.productCode() == null || request.productCode().isBlank()) {
            return DEFAULT_TOKEN_PRODUCT_CODE;
        }
        return request.productCode();
    }
}
