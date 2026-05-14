package wcwdfu.weasel.user.identity.infra;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationDetailKr;

public interface IdentityVerificationDetailKrRepository extends JpaRepository<IdentityVerificationDetailKr, Long> {

    Optional<IdentityVerificationDetailKr> findByCiHash(String ciHash);

    boolean existsByCiHash(String ciHash);
}
