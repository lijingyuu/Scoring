import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.TournamentImportMappingFailureMapper;
import com.scoring.backend.service.AuthService;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 全局每日任务上限（llm.quota.daily-global-jobs）集成测试（H2）：
 * 开放注册下防「注册无限个账号 × 每用户每日 5 次」绕过总量。本类把每用户配额调大、
 * 全局上限钉为 2：两个不同用户各建 1 个任务（LLM 未配置 → 任务快速 FAILED 但
 * created_at 行已存在，配额按行计数），第 3 次创建 429 且 message 含「总量」。
 */
@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:tournament_import_global_quota;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret",
        "llm.providers.glm.api-key=",
        "llm.providers.deepseek.api-key=",
        "llm.quota.daily-parse-per-user=1000",
        "llm.quota.daily-global-jobs=2",
        "import.purge-enabled=false"
})
class TournamentImportGlobalQuotaIntegrationTest {

    private static final Path STORAGE = Path.of(System.getProperty("java.io.tmpdir"),
            "scoring-import-global-quota-" + UUID.randomUUID());

    @DynamicPropertySource
    static void storageProps(DynamicPropertyRegistry registry) {
        registry.add("import.storage-directory", STORAGE::toString);
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TournamentImportJobMapper jobMapper;
    @Autowired
    private TournamentImportDraftMapper draftMapper;
    @Autowired
    private TournamentImportMappingFailureMapper failureMapper;

    @MockBean
    private AuthService authService;

    @BeforeEach
    void setUp() {
        when(authService.verifyToken("token-a")).thenReturn("user-a");
        when(authService.verifyToken("token-b")).thenReturn("user-b");
        failureMapper.delete(new QueryWrapper<>());
        draftMapper.delete(new QueryWrapper<>());
        jobMapper.delete(new QueryWrapper<>());
    }

    @Test
    void thirdJobAcrossUsersIsRejectedWithTotalQuotaMessage() throws Exception {
        // 两个不同用户各建 1 个任务（LLM 未配置 → 异步快速失败，但 created_at 行已存在，计入全局配额）
        upload("token-a");
        upload("token-b");
        assertEquals(2L, jobMapper.selectCount(new QueryWrapper<>()), "两个任务行均应落库");

        // 第 3 次创建（任一用户）：每用户配额已调大不触发，全局上限 2 → 429
        mockMvc.perform(multipart("/api/v1/tournament-import/jobs")
                        .file(xlsxFile("第3次.xlsx"))
                        .param("consent", "true")
                        .header("Authorization", "Bearer token-a"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.message", containsString("总量")));
    }

    private void upload(String token) throws Exception {
        mockMvc.perform(multipart("/api/v1/tournament-import/jobs")
                        .file(xlsxFile("秩序册.xlsx"))
                        .param("consent", "true")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    private static MockMultipartFile xlsxFile(String name) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("名册");
            sheet.createRow(0).createCell(0).setCellValue("组别");
            sheet.createRow(1).createCell(0).setCellValue("研究生男子组");
            workbook.write(out);
            return new MockMultipartFile("file", name,
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray());
        }
    }
}
