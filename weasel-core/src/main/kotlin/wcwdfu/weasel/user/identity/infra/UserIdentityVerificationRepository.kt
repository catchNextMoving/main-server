package wcwdfu.weasel.user.identity.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus
import wcwdfu.weasel.user.identity.domain.UserIdentityVerification
import java.util.*

interface UserIdentityVerificationRepository : JpaRepository<UserIdentityVerification, Long> {
    fun findByProviderAndProviderRef(provider: String?, providerRef: String?): Optional<UserIdentityVerification>

    fun existsByUserAccountIdAndStatus(userId: Long?, status: IdentityVerificationStatus?): Boolean
}
