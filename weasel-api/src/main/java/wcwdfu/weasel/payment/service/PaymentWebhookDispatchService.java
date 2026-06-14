package wcwdfu.weasel.payment.service;

import org.springframework.stereotype.Service;
import wcwdfu.weasel.payment.domain.PaymentTransaction;
import wcwdfu.weasel.payment.domain.PaymentTransactionType;
import wcwdfu.weasel.payment.infra.PaymentTransactionRepository;
import wcwdfu.weasel.payment.infra.PortOnePayment;

@Service
public class PaymentWebhookDispatchService {

    private final PaymentTransactionRepository paymentTransactionRepository;
    private final OneTimePaymentService oneTimePaymentService;
    private final OneTimePaymentRefundService oneTimePaymentRefundService;
    private final SubscriptionPaymentService subscriptionPaymentService;

    public PaymentWebhookDispatchService(
        PaymentTransactionRepository paymentTransactionRepository,
        OneTimePaymentService oneTimePaymentService,
        OneTimePaymentRefundService oneTimePaymentRefundService,
        SubscriptionPaymentService subscriptionPaymentService
    ) {
        this.paymentTransactionRepository = paymentTransactionRepository;
        this.oneTimePaymentService = oneTimePaymentService;
        this.oneTimePaymentRefundService = oneTimePaymentRefundService;
        this.subscriptionPaymentService = subscriptionPaymentService;
    }

    public void confirmPreparedPayment(String paymentId, PortOnePayment payment) {
        PaymentTransaction transaction = paymentTransactionRepository.findByPaymentId(paymentId)
            .orElseThrow(() -> new IllegalArgumentException("Prepared payment transaction not found."));
        if (transaction.getTransactionType() == PaymentTransactionType.ONE_TIME) {
            if (oneTimePaymentRefundService.completeRequestedRefund(paymentId, payment)) {
                return;
            }
            oneTimePaymentService.confirmPreparedPayment(paymentId, payment);
            return;
        }
        if (transaction.getTransactionType() == PaymentTransactionType.SUBSCRIPTION) {
            if (transaction.isPaid()) {
                return;
            }
            subscriptionPaymentService.confirmScheduledPayment(paymentId, payment);
            return;
        }
        throw new IllegalStateException("Unsupported payment transaction type: " + transaction.getTransactionType());
    }
}
