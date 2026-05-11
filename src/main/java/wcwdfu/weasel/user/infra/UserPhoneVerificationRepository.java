package wcwdfu.weasel.user.infra;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.user.domain.UserPhoneVerification;

public interface UserPhoneVerificationRepository extends JpaRepository<UserPhoneVerification, Long> {

    Optional<UserPhoneVerification> findByPhoneE164(String phoneE164);
}

