package wcwdfu.weasel.payment.infra;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.payment.domain.PaymentProduct;

public interface PaymentProductRepository extends JpaRepository<PaymentProduct, Long> {

    Optional<PaymentProduct> findByCode(String code);
}
