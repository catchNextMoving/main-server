package wcwdfu.weasel.user.credit.infra;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.user.credit.domain.UserCreditWallet;

public interface UserCreditWalletRepository extends JpaRepository<UserCreditWallet, Long> {

    Optional<UserCreditWallet> findByUserAccountId(Long userId);
}
