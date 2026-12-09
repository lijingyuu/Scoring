package com.scoring.backend.service.tournamentimport.job;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.common.TooManyRequestsException;
import com.scoring.backend.config.ImportProperties;
import com.scoring.backend.config.LlmProperties;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.TournamentImportMappingFailureMapper;
import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.extract.ExtractionResult;
import com.scoring.backend.service.tournamentimport.parse.DocumentParseService;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;
import com.scoring.backend.service.tournamentimport.parse.ParseOptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ImportJobService 配额接线测试（job25/26 修复）。
 *
 * <p>事故现场：设 {@code LLM_QUOTA_MAXPAGES=300} 后 238/168 页秩序册仍 FAILED(TOO_MANY_PAGES)，
 * 根因是异步流水线调 {@code parseService.parse(content, name)}（两参 = {@link ParseOptions#defaults()}
 * 硬编码 60 页 / 20MB），{@code llm.quota.*} 从未进了解析层。本类锁定「配置 → ParseOptions →
 * parse/parseMulti 入参」这段链路，并钉住产品默认口径（2026-11-19 起 120 页 / 20MB）；非法/null 配置回落解析层 MAX_PDF_PAGES=60 兜底。</p>
 *
 * <p>纯离线：mapper/解析/抽取全为 Mockito 桩，不起 Spring 上下文、不触网、不建真实 job。</p>
 */
class ImportJobServiceTest {

    @TempDir
    Path storage;

    private DocumentParseService parseService;
    private ExtractionRunner extractionRunner;
    private LlmProperties llmProperties;
    private TournamentImportJobMapper jobMapper;
    private ImportJobService service;
    private TournamentImportJob job;

    @BeforeEach
    void setUp() throws IOException {
        jobMapper = mock(TournamentImportJobMapper.class);
        TournamentImportDraftMapper draftMapper = mock(TournamentImportDraftMapper.class);
        TournamentImportMappingFailureMapper failureMapper = mock(TournamentImportMappingFailureMapper.class);
        parseService = mock(DocumentParseService.class);
        extractionRunner = mock(ExtractionRunner.class);
        llmProperties = configuredLlm();
        ImportProperties importProperties = new ImportProperties();
        importProperties.setStorageDirectory(storage.toString());

        service = new ImportJobService(jobMapper, draftMapper, failureMapper, parseService, extractionRunner,
                llmProperties, importProperties, new ObjectMapper(), mock(ExecutorService.class),
                mock(org.springframework.transaction.PlatformTransactionManager.class));

        job = new TournamentImportJob();
        job.setId(25L);
        job.setUserId("user-1");
        job.setStatus(TournamentImportJob.STATUS_PENDING);
        job.setFileName("秩序册.pdf");
        when(jobMapper.selectById(25L)).thenReturn(job);
        Files.write(storage.resolve("25.pdf"), "%PDF-1.7 假字节".getBytes(StandardCharsets.UTF_8));
    }

    /** 主力 profile 配齐 + 交叉关闭：让流水线跑到抽取段而不需要真实密钥 */
    private static LlmProperties configuredLlm() {
        LlmProperties props = new LlmProperties();
        props.setPrimary("glm");
        props.setCrosscheck("none");
        LlmProperties.Provider glm = new LlmProperties.Provider();
        glm.setApiKey("test-key");
        glm.setBaseUrl("http://127.0.0.1:1/v1/");
        glm.setModel("test-model");
        props.getProviders().put("glm", glm);
        return props;
    }

    private void stubParsed(int pages) {
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, pages, "秩序册.pdf", "hash",
                List.of(new ParsedDocument.Unit(DocumentParseService.SOURCE_PAGE, 1, "第一页")));
        when(parseService.parse(any(byte[].class), anyString(), any(ParseOptions.class))).thenReturn(doc);
        when(parseService.parseMulti(anyList(), any(ParseOptions.class))).thenReturn(doc);
        when(extractionRunner.extract(any())).thenReturn(new ExtractionResult(new Draft(), List.of()));
    }

    /** ① llm.quota.max-pages=300 必须真的进 parse 入参（旧实现此处恒为 60） */
    @Test
    void configuredMaxPagesReachesParseCall() {
        llmProperties.getQuota().setMaxPages(300);
        llmProperties.getQuota().setMaxFileMb(50);
        stubParsed(238);

        service.process(25L);

        ParseOptions options = captureParseOptions();
        assertEquals(300, options.effectivePageLimit(), "页数上限来自 llm.quota.max-pages");
        assertEquals(50L * 1024 * 1024, options.effectiveMaxFileBytes(), "文件大小上限来自 llm.quota.max-file-mb");
        assertTrue(options.isEnforceCaps(), "产品路径仍必须启用配额（旁路 unlimited 不得进产品）");
        assertEquals(TournamentImportJob.STATUS_COMPLETED, job.getStatus(),
                "238 页在 300 页上限下应正常完成，errorCode=" + job.getErrorCode());
    }

    /** ② 默认口径红线：不配任何值时是 120 页 / 20MB（2026-11-19 产品决策 60→120；解析层兜底仍 60） */
    @Test
    void productDefaultCapsAreOneTwentyPagesAndTwentyMegabytes() {
        stubParsed(59);

        service.process(25L);

        ParseOptions options = captureParseOptions();
        assertEquals(120, options.effectivePageLimit());
        assertEquals(20L * 1024 * 1024, options.effectiveMaxFileBytes());
        assertEquals(new LlmProperties().getQuota().getMaxPages(), options.effectivePageLimit(),
                "产品默认=quota 字段默认（120），与解析层 MAX_PDF_PAGES=60 兜底有意分离");
        assertTrue(options.isEnforceCaps());
    }

    /** ③ 非法/缺省配置逐项回落默认（yml 写了 0 或负数不应变成「不限页数」） */
    @Test
    void illegalQuotaValuesFallBackToProductDefaults() {
        llmProperties.getQuota().setMaxPages(0);
        llmProperties.getQuota().setMaxFileMb(-1);
        stubParsed(59);

        service.process(25L);

        ParseOptions options = captureParseOptions();
        assertEquals(60, options.effectivePageLimit());
        assertEquals(20L * 1024 * 1024, options.effectiveMaxFileBytes());
    }

    /** ④ 多文件路径（parseMulti）同样吃到配置上限 */
    @Test
    void configuredMaxPagesReachesMultiFileParseCall() throws IOException {
        llmProperties.getQuota().setMaxPages(300);
        stubParsed(238);
        Files.write(storage.resolve("25_1.xlsx"), "假表".getBytes(StandardCharsets.UTF_8));
        Files.write(storage.resolve("25.manifest"),
                List.of("秩序册.pdf", "名册.xlsx"), StandardCharsets.UTF_8);

        service.process(25L);

        ArgumentCaptor<ParseOptions> captor = ArgumentCaptor.forClass(ParseOptions.class);
        verify(parseService).parseMulti(anyList(), captor.capture());
        assertEquals(300, captor.getValue().effectivePageLimit());
        assertEquals(TournamentImportJob.STATUS_COMPLETED, job.getStatus(),
                "errorCode=" + job.getErrorCode());
    }

    /** ⑥ 全局每日任务上限：全体用户当日任务数达到 daily-global-jobs → 429，message 含「总量」 */
    @Test
    void globalDailyJobLimitRejectsWithTotalQuotaMessage() {
        llmProperties.getQuota().setDailyGlobalJobs(2);
        when(jobMapper.selectCount(any())).thenReturn(2L);

        TooManyRequestsException e = assertThrows(TooManyRequestsException.class,
                () -> service.createJob("user-1", xlsxUpload(), true));
        assertTrue(e.getMessage().contains("总量"), "全局上限文案须含「总量」，实际：" + e.getMessage());
    }

    /** ⑦ daily-global-jobs=0 表示不限制：全局计数再大也不拦（同时关掉每用户配额以隔离验证） */
    @Test
    void globalDailyJobLimitDisabledWhenZero() {
        llmProperties.getQuota().setDailyParsePerUser(0);
        llmProperties.getQuota().setDailyGlobalJobs(0);
        when(jobMapper.selectCount(any())).thenReturn(999L);
        doAnswer(invocation -> {
            ((TournamentImportJob) invocation.getArgument(0)).setId(26L);
            return 1;
        }).when(jobMapper).insert(any(TournamentImportJob.class));

        service.createJob("user-1", xlsxUpload(), true);

        verify(jobMapper).insert(any(TournamentImportJob.class));
    }

    private static MockMultipartFile xlsxUpload() {
        return new MockMultipartFile("file", "秩序册.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1});
    }

    private ParseOptions captureParseOptions() {
        ArgumentCaptor<ParseOptions> captor = ArgumentCaptor.forClass(ParseOptions.class);
        verify(parseService).parse(any(byte[].class), anyString(), captor.capture());
        return captor.getValue();
    }

    /** ⑤ parseOptionsOf 纯函数口径（mapper 无关，直接钉语义） */
    @Test
    void parseOptionsOfMapsQuotaOrDefaults() {
        ParseOptions defaults = ImportJobService.parseOptionsOf(new LlmProperties());
        assertEquals(120, defaults.effectivePageLimit());
        assertEquals(20L * 1024 * 1024, defaults.effectiveMaxFileBytes());

        LlmProperties props = new LlmProperties();
        props.getQuota().setMaxPages(300);
        assertEquals(300, ImportJobService.parseOptionsOf(props).effectivePageLimit());
        assertEquals(20L * 1024 * 1024, ImportJobService.parseOptionsOf(props).effectiveMaxFileBytes(),
                "只改页数时文件大小维持默认");
        assertEquals(60, ImportJobService.parseOptionsOf(null).effectivePageLimit(), "null 配置回落默认不抛");
    }
}
