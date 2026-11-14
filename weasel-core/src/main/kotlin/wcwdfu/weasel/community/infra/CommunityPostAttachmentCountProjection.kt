package wcwdfu.weasel.community.infra

interface CommunityPostAttachmentCountProjection {
    val postId: Long?
    val attachmentCount: Long
}
