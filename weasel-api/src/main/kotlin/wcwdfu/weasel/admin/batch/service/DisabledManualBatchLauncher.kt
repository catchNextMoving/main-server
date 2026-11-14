package wcwdfu.weasel.admin.batch.service

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import wcwdfu.weasel.admin.batch.service.ManualBatchLauncher.LaunchResult

@Component
@ConditionalOnProperty(name = ["admin.batch.manual.launcher.mode"], havingValue = "disabled", matchIfMissing = true)
class DisabledManualBatchLauncher : ManualBatchLauncher {
    override fun mode(): String { return "COMMAND_ONLY" }

    override fun launch(requestId: Long): LaunchResult {
        return LaunchResult(
            false,
            mode(),
            "자동 실행기가 비활성화되어 있습니다. 요청 ID로 배치 명령을 직접 실행해야 합니다."
        )
    }
}
