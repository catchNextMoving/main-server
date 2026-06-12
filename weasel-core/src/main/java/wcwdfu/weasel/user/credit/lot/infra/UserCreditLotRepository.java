package wcwdfu.weasel.user.credit.lot.infra;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.user.credit.lot.domain.UserCreditLot;

public interface UserCreditLotRepository extends JpaRepository<UserCreditLot, Long> {

    Optional<UserCreditLot> findByPaymentTransactionPaymentId(String paymentId);
}
