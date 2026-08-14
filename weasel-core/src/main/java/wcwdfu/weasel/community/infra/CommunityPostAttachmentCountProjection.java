package wcwdfu.weasel.community.infra;

public interface CommunityPostAttachmentCountProjection {
    Long getPostId();
    long getAttachmentCount();
}
