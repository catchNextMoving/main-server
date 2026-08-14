package wcwdfu.weasel.community.api.response;

public record CommunityAttachmentUploadResponse(
    String id,
    String fileName,
    String url,
    String contentType,
    long size,
    int sortOrder
) {
}
