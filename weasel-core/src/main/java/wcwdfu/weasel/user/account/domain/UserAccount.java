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

    private static final long NICKNAME_CHANGE_INTERVAL_SECONDS = 7L * 24L * 60L * 60L;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "google_sub", nullable = false, unique = true, length = 128)
    private String googleSub;

    @Column(nullable = false, unique = true, length = 320)
    private String email;

    @Column(name = "email_verified", nullable = false)
    private boolean emailVerified;

    @Column(nullable = false, length = 15)
    private String nickname;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "contact_phone_e164", length = 16)
    private String contactPhoneE164;

    @Column(name = "nickname_changed_at")
    private Instant nicknameChangedAt;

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
        this.nickname = NicknamePolicy.normalizeAndValidate(nickname);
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

    public String getContactPhoneE164() {
        return contactPhoneE164;
    }

    public Instant getNicknameChangedAt() {
        return nicknameChangedAt;
    }

    public Instant getNicknameChangeAvailableAt() {
        return nicknameChangedAt == null
            ? null
            : nicknameChangedAt.plusSeconds(NICKNAME_CHANGE_INTERVAL_SECONDS);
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

    public void updateGoogleProfile(
        String email,
        boolean emailVerified,
        String name,
        String pictureUrl,
        Instant lastLoginAt
    ) {
        this.email = email;
        this.emailVerified = emailVerified;
        this.name = name;
        this.pictureUrl = pictureUrl;
        this.lastLoginAt = lastLoginAt;
    }

    public void changeNickname(String nickname, Instant changedAt) {
        String normalizedNickname = NicknamePolicy.normalizeAndValidate(nickname);
        if (this.nickname.equals(normalizedNickname)) return;
        Instant availableAt = getNicknameChangeAvailableAt();
        if (availableAt != null && changedAt.isBefore(availableAt)) {
            throw new NicknameChangeCooldownException(availableAt);
        }
        this.nickname = normalizedNickname;
        this.nicknameChangedAt = changedAt;
    }

    public void updateContactPhone(InternationalPhoneNumber contactPhone) {
        this.contactPhoneE164 = contactPhone == null ? null : contactPhone.value();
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
