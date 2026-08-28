package wcwdfu.weasel.admin.batch.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
    name = "admin.batch.manual.launcher.mode",
    havingValue = "disabled",
    matchIfMissing = true
)
public class DisabledManualBatchLauncher implements ManualBatchLauncher {

    @Override
    public String mode() {
        return "COMMAND_ONLY";
    }

    @Override
    public LaunchResult launch(Long requestId) {
        return new LaunchResult(
            false,
            mode(),
            "자동 실행기가 비활성화되어 있습니다. 요청 ID로 배치 명령을 직접 실행해야 합니다."
        );
    }
}
