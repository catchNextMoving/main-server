package wcwdfu.weasel.user.account.infra;

import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.user.account.domain.UserAccount;

public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {

    Optional<UserAccount> findByGoogleSub(String googleSub);

    boolean existsByNicknameIgnoreCase(String nickname);

    boolean existsByNicknameIgnoreCaseAndIdNot(String nickname, Long id);

    @Query(
        value = "select pg_advisory_xact_lock(hashtextextended(lower(cast(:nickname as text)), 0))",
        nativeQuery = true
    )
    Object lockNicknameNamespace(@Param("nickname") String nickname);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select user from UserAccount user where user.googleSub = :googleSub")
    Optional<UserAccount> findByGoogleSubForUpdate(@Param("googleSub") String googleSub);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select user from UserAccount user where user.id = :id")
    Optional<UserAccount> findByIdForUpdate(@Param("id") Long id);
}
