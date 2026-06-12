package wcwdfu.weasel.payment.service;

import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Service;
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
import wcwdfu.weasel.payment.api.request.RefundOneTimePaymentRequest;
import wcwdfu.weasel.payment.api.response.RefundOneTimePaymentResponse;
import wcwdfu.weasel.payment.domain.PaymentRefund;
import wcwdfu.weasel.payment.domain.PaymentRefundStatus;
import wcwdfu.weasel.payment.domain.PaymentTransaction;
import wcwdfu.weasel.payment.infra.PaymentRefundRepository;
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository;
import wcwdfu.weasel.payment.infra.PortOnePaymentCancellation;
import wcwdfu.weasel.payment.infra.PortOnePaymentClient;
import wcwdfu.weasel.payment.infra.PortOnePayment;

@Service
public class OneTimePaymentRefundService {

    private static final Duration REFUND_WINDOW = Duration.ofDays(7);

    private final PortOnePaymentClient portOnePaymentClient;
    private final UserAccountService userAccountService;
    private final PaymentTransactionRepository paymentTransactionRepository;
    private final PaymentRefundRepository paymentRefundRepository;
    private final UserCreditWalletRepository walletRepository;
    private final UserCreditLedgerRepository ledgerRepository;
    private final UserCreditLotRepository creditLotRepository;
    private final TransactionTemplate transactionTemplate;

    public OneTimePaymentRefundService(
        PortOnePaymentClient portOnePaymentClient,
        UserAccountService userAccountService,
        PaymentTransactionRepository paymentTransactionRepository,
        PaymentRefundRepository paymentRefundRepository,
        UserCreditWalletRepository walletRepository,
        UserCreditLedgerRepository ledgerRepository,
        UserCreditLotRepository creditLotRepository,
        TransactionTemplate transactionTemplate
    ) {
        this.portOnePaymentClient = portOnePaymentClient;
        this.userAccountService = userAccountService;
        this.paymentTransactionRepository = paymentTransactionRepository;
        this.paymentRefundRepository = paymentRefundRepository;
        this.walletRepository = walletRepository;
        this.ledgerRepository = ledgerRepository;
        this.creditLotRepository = creditLotRepository;
        this.transactionTemplate = transactionTemplate;
    }

    public RefundOneTimePaymentResponse refund(String googleSub, RefundOneTimePaymentRequest request) {
        if (request.paymentId() == null || request.paymentId().isBlank()) {
            throw new IllegalArgumentException("paymentId is required.");
        }
        String reason = reason(request);
        RefundCandidate candidate = transactionTemplate.execute(status -> validateRefundable(googleSub, request.paymentId()));
        PortOnePaymentCancellation cancellation = portOnePaymentClient.cancelPayment(
            request.paymentId(),
            reason,
            candidate.amount()
        );
        return transactionTemplate.execute(status -> applyRefund(googleSub, request.paymentId(), reason, cancellation));
    }

    public boolean completeRequestedRefund(String paymentId, PortOnePayment payment) {
        if (!payment.isCancelled()) {
            return false;
        }
        return Boolean.TRUE.equals(transactionTemplate.execute(status -> completeRequestedRefundInternal(paymentId, payment)));
    }

    private RefundCandidate validateRefundable(String googleSub, String paymentId) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        PaymentTransaction transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow(() -> new IllegalArgumentException("Payment transaction not found."));
        if (!transaction.belongsTo(user)) {
            throw new IllegalArgumentException("Payment transaction does not belong to current user.");
        }
        if (!transaction.isPaid()) {
            throw new IllegalStateException("Only paid payment can be refunded.");
        }
        if (paymentRefundRepository.existsByPaymentTransactionPaymentId(paymentId)) {
            throw new IllegalStateException("Payment refund already exists.");
        }
        Instant paidAt = transaction.getPaidAt();
        if (paidAt == null || paidAt.plus(REFUND_WINDOW).isBefore(Instant.now())) {
            throw new IllegalStateException("Refund window has expired.");
        }
        UserCreditLot lot = creditLotRepository.findByPaymentTransactionPaymentId(paymentId)
            .orElseThrow(() -> new IllegalStateException("Credit lot not found for payment."));
        if (!lot.isUnused()) {
            throw new IllegalStateException("Used token lot cannot be refunded.");
        }
        UserCreditWallet wallet = walletRepository.findByUserAccountId(user.getId())
            .orElseThrow(() -> new IllegalStateException("Credit wallet not found for user: " + user.getId()));
        return new RefundCandidate(transaction.getAmount());
    }

    private RefundOneTimePaymentResponse applyRefund(
        String googleSub,
        String paymentId,
        String reason,
        PortOnePaymentCancellation cancellation
    ) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        PaymentTransaction transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow(() -> new IllegalArgumentException("Payment transaction not found."));
        if (!transaction.belongsTo(user)) {
            throw new IllegalArgumentException("Payment transaction does not belong to current user.");
        }
        if (paymentRefundRepository.existsByPaymentTransactionPaymentId(paymentId)) {
            throw new IllegalStateException("Payment refund already exists.");
        }
        if (!transaction.isPaid()) {
            throw new IllegalStateException("Only paid payment can be refunded.");
        }
        Instant paidAt = transaction.getPaidAt();
        if (paidAt == null || paidAt.plus(REFUND_WINDOW).isBefore(Instant.now())) {
            throw new IllegalStateException("Refund window has expired.");
        }
        UserCreditLot lot = creditLotRepository.findByPaymentTransactionPaymentId(paymentId)
            .orElseThrow(() -> new IllegalStateException("Credit lot not found for payment."));
        if (!lot.isUnused()) {
            throw new IllegalStateException("Used token lot cannot be refunded.");
        }
        UserCreditWallet wallet = walletRepository.findByUserAccountId(user.getId())
            .orElseThrow(() -> new IllegalStateException("Credit wallet not found for user: " + user.getId()));

        PaymentRefund refund = new PaymentRefund(transaction, reason);
        paymentRefundRepository.save(refund);

        if (cancellation.isSucceeded()) {
            refund.markSucceeded(cancellation.cancellationId(), cancellation.cancelledAt());
            lot.markRefunded();
            wallet.subtractTokens(lot.getOriginalAmount());
            transaction.markRefunded(cancellation.cancelledAt());
            ledgerRepository.save(new UserCreditLedger(
                user,
                UserCreditLedgerType.REFUND,
                -lot.getOriginalAmount(),
                wallet.getTokenBalance(),
                "PAYMENT_REFUND",
                transaction.getPaymentId(),
                "ONE_TIME_TOKEN_REFUND"
            ));
        } else if (!cancellation.isRequested()) {
            refund.markFailed(cancellation.cancellationId(), cancellation.failureReason());
        }

        return new RefundOneTimePaymentResponse(
            cancellation.isSucceeded() || cancellation.isRequested(),
            cancellation.isSucceeded(),
            cancellation.status(),
            transaction.getPaymentId(),
            cancellation.cancellationId(),
            refund.getAmount(),
            refund.getCurrency(),
            wallet.getTokenBalance(),
            cancellation.failureReason()
        );
    }

    private boolean completeRequestedRefundInternal(String paymentId, PortOnePayment payment) {
        PaymentRefund refund = paymentRefundRepository.findByPaymentTransactionPaymentId(paymentId)
            .orElse(null);
        if (refund == null) {
            return false;
        }
        if (refund.getStatus() == PaymentRefundStatus.SUCCEEDED) {
            return true;
        }
        if (refund.getStatus() != PaymentRefundStatus.REQUESTED) {
            return false;
        }

        PaymentTransaction transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow(() -> new IllegalArgumentException("Payment transaction not found."));
        UserCreditLot lot = creditLotRepository.findByPaymentTransactionPaymentId(paymentId)
            .orElseThrow(() -> new IllegalStateException("Credit lot not found for payment."));
        UserCreditWallet wallet = walletRepository.findByUserAccountId(transaction.getUserAccount().getId())
            .orElseThrow(() -> new IllegalStateException(
                "Credit wallet not found for user: " + transaction.getUserAccount().getId()
            ));

        if (!lot.isUnused()) {
            throw new IllegalStateException("Used token lot cannot be refunded.");
        }

        refund.markSucceeded(payment.cancellationId(), payment.cancelledAt());
        lot.markRefunded();
        wallet.subtractTokens(lot.getOriginalAmount());
        transaction.markRefunded(payment.cancelledAt());
        ledgerRepository.save(new UserCreditLedger(
            transaction.getUserAccount(),
            UserCreditLedgerType.REFUND,
            -lot.getOriginalAmount(),
            wallet.getTokenBalance(),
            "PAYMENT_REFUND",
            transaction.getPaymentId(),
            "ONE_TIME_TOKEN_REFUND_ASYNC"
        ));
        return true;
    }

    private String reason(RefundOneTimePaymentRequest request) {
        if (request.reason() == null || request.reason().isBlank()) {
            return "Customer requested one-time token refund.";
        }
        return request.reason();
    }

    private record RefundCandidate(
        long amount
    ) {
    }
}
