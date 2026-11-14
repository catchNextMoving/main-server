package wcwdfu.weasel.user.account.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.user.account.domain.UserAccount
import java.util.*

interface UserAccountRepository : JpaRepository<UserAccount, Long> {
    fun findByGoogleSub(googleSub: String?): Optional<UserAccount>

    fun existsByNicknameIgnoreCase(nickname: String?): Boolean

    fun existsByNicknameIgnoreCaseAndIdNot(nickname: String?, id: Long?): Boolean

    @Query(
        value = "select pg_advisory_xact_lock(hashtextextended(lower(cast(:nickname as text)), 0))",
        nativeQuery = true
    )
    fun lockNicknameNamespace(@Param("nickname") nickname: String?): Any?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select user from UserAccount user where user.googleSub = :googleSub")
    fun findByGoogleSubForUpdate(@Param("googleSub") googleSub: String?): Optional<UserAccount>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select user from UserAccount user where user.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long?): Optional<UserAccount>
}
