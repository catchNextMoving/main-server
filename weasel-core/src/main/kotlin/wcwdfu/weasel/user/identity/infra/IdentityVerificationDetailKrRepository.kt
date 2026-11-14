package wcwdfu.weasel.user.identity.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.user.identity.domain.IdentityVerificationDetailKr
import java.util.*

interface IdentityVerificationDetailKrRepository : JpaRepository<IdentityVerificationDetailKr, Long> {
    fun findByCiHash(ciHash: String?): Optional<IdentityVerificationDetailKr>

    fun existsByCiHash(ciHash: String?): Boolean
}
