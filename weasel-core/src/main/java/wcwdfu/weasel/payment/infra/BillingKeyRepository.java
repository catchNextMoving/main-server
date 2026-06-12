package wcwdfu.weasel.payment.infra;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.payment.domain.BillingKey;

public interface BillingKeyRepository extends JpaRepository<BillingKey, Long> {

    Optional<BillingKey> findByBillingKey(String billingKey);
}
