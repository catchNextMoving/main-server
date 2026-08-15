package wcwdfu.weasel.admin.batch.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import wcwdfu.weasel.admin.batch.service.AdminActorResolver;
import wcwdfu.weasel.admin.batch.service.AdminBatchQueryService;

class AdminBatchControllerContractTest {

    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new AdminBatchController(
        mock(AdminActorResolver.class),
        mock(AdminBatchQueryService.class)
    )).setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
        .setControllerAdvice(new AdminBatchApiExceptionHandler())
        .build();

    @Test
    void missingLifecycleCategoryUsesAdminErrorContract() throws Exception {
        mockMvc.perform(get("/api/v1/admin/batch/binance/symbol-lifecycle"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("ADMIN_BATCH_INVALID_REQUEST"))
            .andExpect(jsonPath("$.details.parameter").value("category"));
    }
}
