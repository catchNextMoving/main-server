package wcwdfu.weasel.community.infra;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.community.domain.CommunityPostAttachment;

public interface CommunityPostAttachmentRepository extends JpaRepository<CommunityPostAttachment, UUID> {
    List<CommunityPostAttachment> findAllByPostIdInOrderBySortOrderAsc(Collection<Long> postIds);
    List<CommunityPostAttachment> findAllByPostIdOrderBySortOrderAsc(Long postId);

    @Query("""
        select attachment.post.id as postId, count(attachment.id) as attachmentCount
        from CommunityPostAttachment attachment
        where attachment.post.id in :postIds
        group by attachment.post.id
        """)
    List<CommunityPostAttachmentCountProjection> countByPostIdIn(@Param("postIds") Collection<Long> postIds);

    @EntityGraph(attributePaths = {"post", "uploader"})
    Optional<CommunityPostAttachment> findWithRelationsById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = {"post", "uploader"})
    Optional<CommunityPostAttachment> findLockedWithRelationsById(UUID id);

    List<CommunityPostAttachment> findAllByPostIsNullAndCreatedAtBeforeOrderByCreatedAtAsc(
        Instant cutoff,
        Pageable pageable
    );
}
