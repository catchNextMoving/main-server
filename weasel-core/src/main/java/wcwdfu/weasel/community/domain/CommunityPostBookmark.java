package wcwdfu.weasel.community.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(name = "community_post_bookmark")
public class CommunityPostBookmark {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "post_id", nullable = false)
    private CommunityPost post;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserAccount user;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CommunityPostBookmark() {
    }

    public CommunityPostBookmark(CommunityPost post, UserAccount user) {
        this.post = post;
        this.user = user;
    }

    public Long getId() { return id; }
    public CommunityPost getPost() { return post; }
    public UserAccount getUser() { return user; }
    public Instant getCreatedAt() { return createdAt; }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }
}
