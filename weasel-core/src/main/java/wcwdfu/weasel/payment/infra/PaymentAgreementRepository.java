package wcwdfu.weasel.payment.infra;

import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.payment.domain.PaymentAgreement;

public interface PaymentAgreementRepository extends JpaRepository<PaymentAgreement, Long> {
}
