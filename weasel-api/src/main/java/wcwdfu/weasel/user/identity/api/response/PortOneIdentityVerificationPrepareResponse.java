package wcwdfu.weasel.user.identity.api.response;

public record PortOneIdentityVerificationPrepareResponse(
    String storeId,
    String channelKey,
    String identityVerificationId
) {
}
