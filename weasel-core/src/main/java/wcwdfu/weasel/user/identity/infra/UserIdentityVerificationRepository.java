package wcwdfu.weasel.user.identity.infra;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus;
import wcwdfu.weasel.user.identity.domain.UserIdentityVerification;

public interface UserIdentityVerificationRepository extends JpaRepository<UserIdentityVerification, Long> {

    Optional<UserIdentityVerification> findByProviderAndProviderRef(String provider, String providerRef);

    boolean existsByUserAccountIdAndStatus(Long userId, IdentityVerificationStatus status);
}
