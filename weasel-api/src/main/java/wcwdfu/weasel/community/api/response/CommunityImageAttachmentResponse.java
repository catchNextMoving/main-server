package wcwdfu.weasel.community.api.response;

public record CommunityImageAttachmentResponse(
    String id,
    String fileName,
    String url,
    String contentType,
    long size,
    int sortOrder
) {
}
