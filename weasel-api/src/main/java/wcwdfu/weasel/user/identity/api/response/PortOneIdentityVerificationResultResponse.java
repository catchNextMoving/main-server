package wcwdfu.weasel.user.identity.api.response;

public record PortOneIdentityVerificationResultResponse(
    boolean verified,
    boolean trialGranted,
    boolean duplicateIdentity,
    long tokenBalance
) {
}
