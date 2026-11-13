package wcwdfu.weasel.community.infra

interface CommunityNoticeSummaryProjection {
    val postId: Long?
    val locale: String?
    val title: String?
    val contentText: String?
}
