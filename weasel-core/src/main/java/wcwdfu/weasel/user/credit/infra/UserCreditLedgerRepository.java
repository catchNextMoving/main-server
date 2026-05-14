package wcwdfu.weasel.user.credit.infra;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.user.credit.domain.UserCreditLedger;

public interface UserCreditLedgerRepository extends JpaRepository<UserCreditLedger, Long> {

    List<UserCreditLedger> findByUserAccountIdOrderByCreatedAtDesc(Long userId);
}
