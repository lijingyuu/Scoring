package com.scoring.backend.service.tournamentimport.job;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.TournamentImportMappingFailureMapper;
import com.scoring.backend.mapper.UserMapper;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * LLM 未配置（api-key 空）时导入任务应直接 FAILED(LLM_NOT_CONFIGURED)，不得进入抽取。
 */
@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:tournament_import_llm_off;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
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
        "import.purge-enabled=false"
})
class TournamentImportLlmUnconfiguredIntegrationTest {

    private static final String AUTH = "Bearer test-token";
    private static final Path STORAGE = Path.of(System.getProperty("java.io.tmpdir"),
            "scoring-import-llm-off-" + UUID.randomUUID());

    @DynamicPropertySource
    static void storageProps(DynamicPropertyRegistry registry) {
        registry.add("import.storage-directory", STORAGE::toString);
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private TournamentImportJobMapper jobMapper;
    @Autowired
    private TournamentImportDraftMapper draftMapper;
    @Autowired
    private TournamentImportMappingFailureMapper failureMapper;
    @Autowired
    private UserMapper userMapper;

    @MockBean
    private AuthService authService;

    @BeforeEach
    void setUp() {
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        AiImportTestUsers.enabled(userMapper, "user-1");
        failureMapper.delete(new QueryWrapper<>());
        draftMapper.delete(new QueryWrapper<>());
        jobMapper.delete(new QueryWrapper<>());
    }

    @Test
    void unconfiguredLlmFailsJob() throws Exception {
        String response = mockMvc.perform(multipart("/api/v1/tournament-import/jobs")
                        .file(xlsxFile())
                        .param("consent", "true")
                        .header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long jobId = objectMapper.readTree(response).path("data").path("id").asLong();

        long deadline = System.currentTimeMillis() + 10_000;
        JsonNode job = null;
        while (System.currentTimeMillis() < deadline) {
            String body = mockMvc.perform(get("/api/v1/tournament-import/jobs/" + jobId)
                            .header("Authorization", AUTH))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            job = objectMapper.readTree(body).path("data");
            String status = job.path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status)) {
                break;
            }
            Thread.sleep(40);
        }
        assertEquals("FAILED", job.path("status").asText());
        assertEquals("LLM_NOT_CONFIGURED", job.path("errorCode").asText());
        assertEquals(0L, draftMapper.selectCount(new QueryWrapper<>()));
        assertEquals(TournamentImportJob.STATUS_FAILED, jobMapper.selectById(jobId).getStatus());
    }

    private static MockMultipartFile xlsxFile() throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("名册");
            sheet.createRow(0).createCell(0).setCellValue("组别");
            sheet.createRow(1).createCell(0).setCellValue("研究生男子组");
            workbook.write(out);
            return new MockMultipartFile("file", "无模型.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray());
        }
    }
}
