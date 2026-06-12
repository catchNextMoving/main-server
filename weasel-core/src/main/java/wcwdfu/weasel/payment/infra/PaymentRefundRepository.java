package wcwdfu.weasel.payment.infra;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.payment.domain.PaymentRefund;

public interface PaymentRefundRepository extends JpaRepository<PaymentRefund, Long> {

    Optional<PaymentRefund> findByPaymentTransactionPaymentId(String paymentId);

    boolean existsByPaymentTransactionPaymentId(String paymentId);
}
