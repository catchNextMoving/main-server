package wcwdfu.weasel.user.account.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import wcwdfu.weasel.user.credit.domain.UserCreditWallet;

@Entity
@Table(name = "user_account")
public class UserAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "google_sub", nullable = false, unique = true, length = 128)
    private String googleSub;

    @Column(nullable = false, unique = true, length = 320)
    private String email;

    @Column(name = "email_verified", nullable = false)
    private boolean emailVerified;

    @Column(nullable = false, length = 60)
    private String nickname;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "picture_url", length = 500)
    private String pictureUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private UserRole role;

    @Column(name = "last_login_at", nullable = false)
    private Instant lastLoginAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToOne(mappedBy = "userAccount", cascade = CascadeType.ALL, orphanRemoval = true)
    private UserCreditWallet creditWallet;

    protected UserAccount() {
    }

    public UserAccount(
        String googleSub,
        String email,
        boolean emailVerified,
        String nickname,
        String name,
        String pictureUrl,
        Instant lastLoginAt
    ) {
        this.googleSub = googleSub;
        this.email = email;
        this.emailVerified = emailVerified;
        this.nickname = nickname;
        this.name = name;
        this.pictureUrl = pictureUrl;
        this.status = UserStatus.ACTIVE;
        this.role = UserRole.USER;
        this.lastLoginAt = lastLoginAt;
    }

    public Long getId() {
        return id;
    }

    public String getGoogleSub() {
        return googleSub;
    }

    public String getEmail() {
        return email;
    }

    public boolean isEmailVerified() {
        return emailVerified;
    }

    public String getNickname() {
        return nickname;
    }

    public String getName() {
        return name;
    }

    public String getPictureUrl() {
        return pictureUrl;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public UserStatus getStatus() {
        return status;
    }

    public UserRole getRole() {
        return role;
    }

    public UserCreditWallet getCreditWallet() {
        return creditWallet;
    }

    public void attachCreditWallet(UserCreditWallet creditWallet) {
        this.creditWallet = creditWallet;
        creditWallet.attachUser(this);
    }

    public void updateProfile(
        String email,
        boolean emailVerified,
        String nickname,
        String name,
        String pictureUrl,
        Instant lastLoginAt
    ) {
        this.email = email;
        this.emailVerified = emailVerified;
        this.nickname = nickname;
        this.name = name;
        this.pictureUrl = pictureUrl;
        this.lastLoginAt = lastLoginAt;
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
