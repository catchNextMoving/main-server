package wcwdfu.weasel.user.infra;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.user.domain.UserAccount;

public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {

    Optional<UserAccount> findByGoogleSub(String googleSub);
}

