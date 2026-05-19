package wcwdfu.weasel.user.identity.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;
import wcwdfu.weasel.user.credit.domain.UserCreditLedger;
import wcwdfu.weasel.user.credit.domain.UserCreditLedgerType;
import wcwdfu.weasel.user.credit.domain.UserCreditWallet;
import wcwdfu.weasel.user.credit.infra.UserCreditLedgerRepository;
import wcwdfu.weasel.user.credit.infra.UserCreditWalletRepository;
import wcwdfu.weasel.user.identity.api.response.PortOneIdentityVerificationPrepareResponse;
import wcwdfu.weasel.user.identity.api.response.PortOneIdentityVerificationResultResponse;
import wcwdfu.weasel.user.identity.config.PortOneProperties;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationDetailKr;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationStatus;
import wcwdfu.weasel.user.identity.domain.IdentityVerificationType;
import wcwdfu.weasel.user.identity.domain.UserIdentityVerification;
import wcwdfu.weasel.user.identity.infra.IdentityVerificationDetailKrRepository;
import wcwdfu.weasel.user.identity.infra.PortOneIdentityVerificationClient;
import wcwdfu.weasel.user.identity.infra.UserIdentityVerificationRepository;

@Service
public class KrIdentityVerificationService {

    private static final long TRIAL_TOKEN_AMOUNT = 3L;
    private static final Duration VERIFICATION_TTL = Duration.ofMinutes(30);
    private static final String PROVIDER_PORTONE = "PORTONE";
    private static final String JURISDICTION_KR = "KR";

    private final PortOneProperties portOneProperties;
    private final PortOneIdentityVerificationClient portOneClient;
    private final IdentityHashService identityHashService;
    private final UserAccountService userAccountService;
    private final UserIdentityVerificationRepository identityVerificationRepository;
    private final IdentityVerificationDetailKrRepository detailKrRepository;
    private final UserCreditWalletRepository walletRepository;
    private final UserCreditLedgerRepository ledgerRepository;
    private final TransactionTemplate transactionTemplate;

    public KrIdentityVerificationService(
        PortOneProperties portOneProperties,
        PortOneIdentityVerificationClient portOneClient,
        IdentityHashService identityHashService,
        UserAccountService userAccountService,
        UserIdentityVerificationRepository identityVerificationRepository,
        IdentityVerificationDetailKrRepository detailKrRepository,
        UserCreditWalletRepository walletRepository,
        UserCreditLedgerRepository ledgerRepository,
        TransactionTemplate transactionTemplate
    ) {
        this.portOneProperties = portOneProperties;
        this.portOneClient = portOneClient;
        this.identityHashService = identityHashService;
        this.userAccountService = userAccountService;
        this.identityVerificationRepository = identityVerificationRepository;
        this.detailKrRepository = detailKrRepository;
        this.walletRepository = walletRepository;
        this.ledgerRepository = ledgerRepository;
        this.transactionTemplate = transactionTemplate;
    }

    public PortOneIdentityVerificationPrepareResponse preparePortOneVerification(String googleSub) {
        portOneProperties.validateReady();
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        String identityVerificationId = "identity-verification-" + UUID.randomUUID();

        identityVerificationRepository.save(new UserIdentityVerification(
            user,
            JURISDICTION_KR,
            IdentityVerificationType.IDENTITY,
            IdentityVerificationStatus.PENDING,
            PROVIDER_PORTONE,
            identityVerificationId,
            null,
            Instant.now().plus(VERIFICATION_TTL)
        ));

        return new PortOneIdentityVerificationPrepareResponse(
            portOneProperties.storeId(),
            portOneProperties.identityChannelKey(),
            identityVerificationId
        );
    }

    public PortOneIdentityVerificationResultResponse completePortOneVerification(
        String googleSub,
        String identityVerificationId
    ) {
        if (identityVerificationId == null || identityVerificationId.isBlank()) {
            throw new IllegalArgumentException("identityVerificationId is required.");
        }

        JsonNode verification = portOneClient.getIdentityVerification(identityVerificationId);
        return transactionTemplate.execute(status -> completeVerifiedIdentity(
            googleSub,
            identityVerificationId,
            verification
        ));
    }

    private PortOneIdentityVerificationResultResponse completeVerifiedIdentity(
        String googleSub,
        String identityVerificationId,
        JsonNode verification
    ) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        UserCreditWallet wallet = walletRepository.findByUserAccountId(user.getId())
            .orElseThrow(() -> new IllegalStateException("Credit wallet not found for user: " + user.getId()));
        UserIdentityVerification pendingVerification = identityVerificationRepository
            .findByProviderAndProviderRef(PROVIDER_PORTONE, identityVerificationId)
            .orElseThrow(() -> new IllegalArgumentException("Prepared identity verification not found."));

        if (!pendingVerification.belongsTo(user)) {
            throw new IllegalArgumentException("Identity verification does not belong to current user.");
        }

        if (pendingVerification.getStatus() == IdentityVerificationStatus.VERIFIED) {
            return new PortOneIdentityVerificationResultResponse(true, false, false, wallet.getTokenBalance());
        }

        Instant now = Instant.now();
        if (pendingVerification.isExpired(now)) {
            pendingVerification.markExpired();
            return new PortOneIdentityVerificationResultResponse(false, false, false, wallet.getTokenBalance());
        }

        String portOneStatus = textValue(verification, "status");
        if (!"VERIFIED".equals(portOneStatus)) {
            if ("FAILED".equals(portOneStatus)) {
                pendingVerification.markFailed();
            }
            return new PortOneIdentityVerificationResultResponse(false, false, false, wallet.getTokenBalance());
        }

        String ciHash = identityHashService.hmacSha256(requiredTextValue(verification, "ci"));
        if (detailKrRepository.findByCiHash(ciHash).isPresent()) {
            pendingVerification.markVerified(now);
            return new PortOneIdentityVerificationResultResponse(true, false, true, wallet.getTokenBalance());
        }
        String phoneE164 = normalizeKrPhone(requiredTextValue(verification, "phoneNumber"));
        String phoneHash = identityHashService.hmacSha256(phoneE164);
        String di = textValue(verification, "di");
        String diHash = di == null ? null : identityHashService.hmacSha256(di);
        String carrier = textValue(verification, "operator");

        pendingVerification.markVerified(now);
        detailKrRepository.save(new IdentityVerificationDetailKr(
            pendingVerification,
            phoneE164,
            phoneHash,
            ciHash,
            diHash,
            carrier
        ));

        wallet.addTokens(TRIAL_TOKEN_AMOUNT);
        ledgerRepository.save(new UserCreditLedger(
            user,
            UserCreditLedgerType.TRIAL_GRANT,
            TRIAL_TOKEN_AMOUNT,
            wallet.getTokenBalance(),
            "IDENTITY_VERIFICATION",
            identityVerificationId,
            "KR_PORTONE_FIRST_CI"
        ));

        return new PortOneIdentityVerificationResultResponse(true, true, false, wallet.getTokenBalance());
    }

    private String requiredTextValue(JsonNode node, String fieldName) {
        String value = textValue(node, fieldName);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("PortOne verification response does not contain " + fieldName + ".");
        }
        return value;
    }

    private String textValue(JsonNode node, String fieldName) {
        if (node == null) {
            return null;
        }
        JsonNode direct = node.get(fieldName);
        if (direct != null && direct.isTextual()) {
            return direct.asText();
        }
        for (JsonNode child : node) {
            String found = textValue(child, fieldName);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private String normalizeKrPhone(String phoneNumber) {
        String digits = phoneNumber.replaceAll("[^0-9]", "");
        if (digits.startsWith("82")) {
            return "+" + digits;
        }
        if (digits.startsWith("0")) {
            return "+82" + digits.substring(1);
        }
        throw new IllegalArgumentException("Unsupported KR phone number format: " + phoneNumber);
    }
}
