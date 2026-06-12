package wcwdfu.weasel.user.credit.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(name = "user_credit_wallet")
public class UserCreditWallet {

    private static final long DEFAULT_TOKEN_BALANCE = 0L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private UserAccount userAccount;

    @Column(name = "token_balance", nullable = false)
    private long tokenBalance;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserCreditWallet() {
    }

    public UserCreditWallet(long tokenBalance) {
        this.tokenBalance = tokenBalance;
    }

    public static UserCreditWallet createDefault() {
        return new UserCreditWallet(DEFAULT_TOKEN_BALANCE);
    }

    public void attachUser(UserAccount userAccount) {
        this.userAccount = userAccount;
    }

    public long getTokenBalance() {
        return tokenBalance;
    }

    public void addTokens(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Token amount must be positive.");
        }
        this.tokenBalance += amount;
    }

    public void subtractTokens(long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Token amount must be positive.");
        }
        if (tokenBalance < amount) {
            throw new IllegalStateException("Insufficient token balance.");
        }
        this.tokenBalance -= amount;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
