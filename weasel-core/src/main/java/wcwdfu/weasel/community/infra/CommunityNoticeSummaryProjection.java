package wcwdfu.weasel.community.infra;

public interface CommunityNoticeSummaryProjection {
    Long getPostId();
    String getLocale();
    String getTitle();
    String getContentText();
}
