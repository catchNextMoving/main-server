package wcwdfu.weasel.auth.api.request;

public record UpdateMyProfileRequest(
    String nickname,
    String phoneNumber
) {
}
