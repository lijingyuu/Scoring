package com.scoring.backend.service.tournamentimport.job;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.config.ImportProperties;
import com.scoring.backend.config.LlmProperties;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.domain.entity.TournamentImportMappingFailure;
import com.scoring.backend.domain.vo.TournamentImportJobVO;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.TournamentImportMappingFailureMapper;
import com.scoring.backend.common.ForbiddenException;
import com.scoring.backend.common.TooManyRequestsException;
import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.extract.ExtractionAbortException;
import com.scoring.backend.service.tournamentimport.extract.ExtractionResult;
import com.scoring.backend.service.tournamentimport.extract.PromptBuilder;
import com.scoring.backend.service.tournamentimport.parse.DocumentParseService;
import com.scoring.backend.service.tournamentimport.parse.ImportParseException;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;
import com.scoring.backend.service.tournamentimport.parse.ParseOptions;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;

/**
 * 导入任务编排（实施方案 §7）：上传校验 → 文件落地 → PARSING → EXTRACTING → 草稿落库。
 *
 * <p>状态机：PENDING（已落库排队）→ PARSING（确定性解析）→ EXTRACTING（LLM 抽取）→
 * COMPLETED（草稿 + mapping_failure 就绪）/ FAILED（error_code 区分原因）。</p>
 *
 * <p>失败码：BUSY（线程池拒绝）、LLM_NOT_CONFIGURED、LLM_QUOTA、解析层原码
 * （FILE_TOO_LARGE / TOO_MANY_PAGES / UNSUPPORTED_DOC / UNSUPPORTED_FORMAT / EMPTY_FILE /
 * PARSE_FAILED）、FAILED（未预期异常兜底）。</p>
 */
@Service
public class ImportJobService {

    private static final Logger log = LoggerFactory.getLogger(ImportJobService.class);

    public static final String ERROR_BUSY = "BUSY";
    public static final String ERROR_LLM_NOT_CONFIGURED = "LLM_NOT_CONFIGURED";
    public static final String ERROR_FAILED = "FAILED";

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("xlsx", "xls", "pdf", "docx");
    private static final int DRIFT_DAYS = 7;
    private static final DateTimeFormatter DATETIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 多文件上传上限：1~3 个，单文件上限走 {@code llm.quota.max-file-mb}（默认 20MB），总大小 ≤max(40MB, 单文件上限) */
    public static final int MAX_FILES = 3;
    public static final long MAX_TOTAL_BYTES = 40L * 1024 * 1024;
    private static final int FILE_NAME_COLUMN_MAX = 255;
    private static final int FILE_HASH_COLUMN_MAX = 128;

    private final TournamentImportJobMapper jobMapper;
    private final TournamentImportDraftMapper draftMapper;
    private final TournamentImportMappingFailureMapper failureMapper;
    private final DocumentParseService parseService;
    private final ExtractionRunner extractionRunner;
    private final LlmProperties llmProperties;
    private final ImportProperties importProperties;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor;
    /** W5：草稿行 + N 条映射失败行同事务（persistDraft 为异步流水线内部调用，@Transactional 代理不生效） */
    private final TransactionTemplate transactionTemplate;

    public ImportJobService(TournamentImportJobMapper jobMapper,
                            TournamentImportDraftMapper draftMapper,
                            TournamentImportMappingFailureMapper failureMapper,
                            DocumentParseService parseService,
                            ExtractionRunner extractionRunner,
                            LlmProperties llmProperties,
                            ImportProperties importProperties,
                            ObjectMapper objectMapper,
                            ExecutorService tournamentImportExecutor,
                            PlatformTransactionManager transactionManager) {
        this.jobMapper = jobMapper;
        this.draftMapper = draftMapper;
        this.failureMapper = failureMapper;
        this.parseService = parseService;
        this.extractionRunner = extractionRunner;
        this.llmProperties = llmProperties;
        this.importProperties = importProperties;
        this.objectMapper = objectMapper;
        this.executor = tournamentImportExecutor;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ---------- 创建 ----------

    /**
     * 创建导入任务：同步完成全部上传前置校验（同意书 / 扩展名 / 大小 / 每日配额），
     * 文件落盘后异步执行解析与抽取。
     *
     * @throws IllegalArgumentException 同意书缺失、文件为空或类型不支持
     * @throws TooManyRequestsException 当日解析次数用尽
     */
    public TournamentImportJobVO createJob(String userId, MultipartFile file, boolean consent) {
        return createJob(userId, file == null ? List.of() : List.of(file), consent);
    }

    /**
     * 创建导入任务（多文件版）：1~3 个文件，逐文件校验类型/大小，总大小 ≤max(40MB, 单文件上限)；
     * 文件落盘后异步解析。首文件为主文件（doc_type 取首文件），
     * file_name/file_hash 存各文件拼接值（超列宽截断，完整文件名另存本地 manifest 供解析/清理）。
     */
    public TournamentImportJobVO createJob(String userId, List<MultipartFile> files, boolean consent) {
        if (!consent) {
            throw new IllegalArgumentException("请先阅读并勾选隐私与合规须知");
        }
        if (files == null || files.isEmpty()) {
            throw new IllegalArgumentException("请选择要上传的秩序册文件");
        }
        if (files.size() > MAX_FILES) {
            throw new IllegalArgumentException("最多上传 " + MAX_FILES + " 个文件（当前 " + files.size() + " 个）");
        }
        long maxBytes = maxFileBytes();
        List<UploadFile> uploads = new java.util.ArrayList<>();
        long totalBytes = 0;
        for (int i = 0; i < files.size(); i++) {
            MultipartFile file = files.get(i);
            if (file == null || file.isEmpty()) {
                throw new IllegalArgumentException("文件内容为空，请重新上传");
            }
            String originalName = StrUtil.blankToDefault(file.getOriginalFilename(), "");
            String ext = extension(originalName);
            if (!ALLOWED_EXTENSIONS.contains(ext)) {
                throw new IllegalArgumentException("仅支持 xlsx / xls / pdf / docx 文件");
            }
            if (file.getSize() > maxBytes) {
                throw new IllegalArgumentException("文件超过 " + (maxBytes / 1024 / 1024) + "MB 上限，请压缩后重新上传");
            }
            byte[] content;
            try {
                content = file.getBytes();
            } catch (IOException e) {
                throw new IllegalArgumentException("读取上传文件失败，请重试");
            }
            if (content.length == 0) {
                throw new IllegalArgumentException("文件内容为空，请重新上传");
            }
            String name = originalName.isEmpty() ? ((i == 0 ? "秩序册" : "文件" + i) + "." + ext) : originalName;
            uploads.add(new UploadFile(uploads.size(), name, ext, content));
            totalBytes += content.length;
        }
        long totalLimitBytes = Math.max(MAX_TOTAL_BYTES, maxBytes);
        if (totalBytes > totalLimitBytes) {
            throw new IllegalArgumentException("文件总大小超过 " + (totalLimitBytes / 1024 / 1024)
                    + "MB 上限，请压缩后重新上传");
        }
        checkDailyQuota(userId);
        checkGlobalDailyQuota();

        TournamentImportJob job = new TournamentImportJob();
        job.setUserId(userId);
        job.setStatus(TournamentImportJob.STATUS_PENDING);
        job.setDocType(docTypeOf(uploads.get(0).ext()));
        job.setFileName(truncate(uploads.stream().map(UploadFile::name)
                .collect(java.util.stream.Collectors.joining(",")), FILE_NAME_COLUMN_MAX));
        job.setFileHash(truncate(uploads.stream().map(u -> sha256Hex(u.content()))
                .collect(java.util.stream.Collectors.joining(",")), FILE_HASH_COLUMN_MAX));
        job.setModelGl(modelOf(llmProperties.getPrimaryProvider()));
        job.setModelDs(modelOf(llmProperties.getCrossCheckProvider()));
        job.setPromptVersion(PromptBuilder.PROMPT_VERSION);
        LocalDateTime now = LocalDateTime.now();
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        jobMapper.insert(job);

        try {
            for (UploadFile upload : uploads) {
                Path target = filePath(job.getId(), upload.index(), upload.ext());
                Files.createDirectories(target.getParent());
                Files.write(target, upload.content(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            }
            if (uploads.size() > 1) {
                writeManifest(job.getId(), uploads.stream().map(UploadFile::name).toList());
            }
        } catch (IOException e) {
            job.setStatus(TournamentImportJob.STATUS_FAILED);
            job.setErrorCode(ERROR_FAILED);
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);
            deleteStoredFiles(job.getId(), uploads);
            log.error("import_file_write_failed jobId={}", job.getId(), e);
            throw new IllegalStateException("保存上传文件失败，请稍后再试");
        }

        try {
            executor.execute(() -> process(job.getId()));
        } catch (RejectedExecutionException e) {
            job.setStatus(TournamentImportJob.STATUS_FAILED);
            job.setErrorCode(ERROR_BUSY);
            job.setUpdatedAt(LocalDateTime.now());
            jobMapper.updateById(job);
            log.warn("import_job_rejected_busy jobId={}", job.getId());
        }
        return toVO(job);
    }

    /** 上传文件落地前的内存视图 */
    private record UploadFile(int index, String name, String ext, byte[] content) {
    }

    // ---------- 查询 ----------

    public TournamentImportJobVO getJob(String userId, long jobId) {
        TournamentImportJob job = jobMapper.selectById(jobId);
        if (job == null) {
            throw new IllegalArgumentException("导入任务不存在");
        }
        if (!StrUtil.equals(userId, job.getUserId())) {
            throw new ForbiddenException("仅本人可查看该导入任务");
        }
        return toVO(job);
    }

    // ---------- 异步流水线 ----------

    void process(long jobId) {
        TournamentImportJob job = jobMapper.selectById(jobId);
        if (job == null) {
            return;
        }
        try {
            updateStatus(job, TournamentImportJob.STATUS_PARSING, null);

            List<String> names = storedFileNames(job);
            // 页数/文件大小上限走配置（llm.quota.max-pages / max-file-mb）：字段默认 120 页 / 20MB
            // （2026-11-19 产品决策 60→120）；非法值(<=0)回落解析层 MAX_PDF_PAGES=60 硬兜底。
            // 旧实现两参 parse 用 ParseOptions.defaults() 硬编码 60/20，导致 yml/env 配额无效
            // （job25/26 FAILED TOO_MANY_PAGES）。运行期以 llm.quota.max-pages=120 为准。
            ParseOptions parseOptions = parseOptionsOf(llmProperties);
            ParsedDocument document;
            if (names.size() <= 1) {
                Path path = filePath(job);
                byte[] content = Files.readAllBytes(path);
                document = parseService.parse(content, names.isEmpty() ? job.getFileName() : names.get(0),
                        parseOptions);
            } else {
                List<DocumentParseService.InputFile> inputs = new java.util.ArrayList<>();
                for (int i = 0; i < names.size(); i++) {
                    Path path = filePath(job.getId(), i, extension(names.get(i)));
                    inputs.add(new DocumentParseService.InputFile(Files.readAllBytes(path), names.get(i)));
                }
                document = parseService.parseMulti(inputs, parseOptions);
            }
            job.setDocType(docTypeOfParsed(document.getDocType()));
            job.setPageCount(document.getPageCount());
            job.setFileHash(truncate(
                    StrUtil.isBlank(document.getFileHash()) ? job.getFileHash() : document.getFileHash(),
                    FILE_HASH_COLUMN_MAX));
            updateStatus(job, TournamentImportJob.STATUS_PARSING, null);

            if (!llmConfigured(document)) {
                fail(job, ERROR_LLM_NOT_CONFIGURED);
                return;
            }

            updateStatus(job, TournamentImportJob.STATUS_EXTRACTING, null);
            ExtractionResult result = extractionRunner.extract(document);
            Draft draft = result.getDraft();
            // Schema §5.5（2026-11-17 增补）：抽取失败清单随草稿持久化，复核页展示"该段转人工补录"
            draft.setExtractionFailures(result.getFailures());
            if (draft.getSchemaVersion() == null) {
                draft.setSchemaVersion(1);
            }

            persistDraft(job, draft);
            updateStatus(job, TournamentImportJob.STATUS_COMPLETED, null);
        } catch (ImportParseException e) {
            fail(job, e.getErrorCode());
        } catch (ExtractionAbortException e) {
            fail(job, e.getCode());
        } catch (Exception e) {
            log.error("import_job_failed jobId={}", jobId, e);
            fail(job, ERROR_FAILED);
        }
    }

    /**
     * W5：草稿 insert + N 条 mapping_failure insert 同一事务；任一失败整体回滚，
     * 避免半成品 EDITING 草稿对复核页可见。包内可见供事务用例直接调用。
     */
    void persistDraft(TournamentImportJob job, Draft draft) {
        transactionTemplate.executeWithoutResult(status -> persistDraftRows(job, draft));
    }

    private void persistDraftRows(TournamentImportJob job, Draft draft) {
        String json;
        try {
            json = objectMapper.writeValueAsString(draft);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("草稿序列化失败", e);
        }
        LocalDateTime now = LocalDateTime.now();
        TournamentImportDraft row = new TournamentImportDraft();
        row.setJobId(job.getId());
        row.setUserId(job.getUserId());
        row.setSchemaVersion(draft.getSchemaVersion());
        row.setDraftJson(json);
        row.setStatus(TournamentImportDraft.STATUS_EDITING);
        row.setExpiresAt(now.plusDays(DRIFT_DAYS));
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        draftMapper.insert(row);

        List<Draft.DivisionDraft> divisions = draft.getDivisions();
        if (divisions != null) {
            for (Draft.DivisionDraft division : divisions) {
                insertMappingFailures(row.getId(), displayName(division), division.getRuleMapping());
            }
        }
        insertMappingFailures(row.getId(), "整个赛事", draft.getRuleMapping());
    }

    private void insertMappingFailures(Long draftId, String divisionName, Draft.RuleMappingDraft ruleMapping) {
        if (ruleMapping == null || !"UNMAPPABLE".equals(ruleMapping.getStatus())) {
            return;
        }
        List<Draft.UnmappableReason> reasons = ruleMapping.getUnmappableReasons();
        if (reasons == null || reasons.isEmpty()) {
            insertMappingFailure(draftId, divisionName, null, null);
            return;
        }
        for (Draft.UnmappableReason reason : reasons) {
            if (reason == null) {
                continue;
            }
            insertMappingFailure(draftId, divisionName, reason.getRawText(), reason.getNearestSuggestion());
        }
    }

    private void insertMappingFailure(Long draftId, String divisionName, String rawText, String suggestion) {
        TournamentImportMappingFailure failure = new TournamentImportMappingFailure();
        failure.setDraftId(draftId);
        failure.setDivisionName(truncate(divisionName, 64));
        failure.setRawRuleText(rawText);
        failure.setNearestSuggestion(truncate(suggestion, 255));
        failure.setResolution(TournamentImportMappingFailure.RESOLUTION_PENDING);
        failure.setCreatedAt(LocalDateTime.now());
        failureMapper.insert(failure);
    }

    // ---------- 辅助 ----------

    private void updateStatus(TournamentImportJob job, String status, String errorCode) {
        job.setStatus(status);
        job.setErrorCode(errorCode);
        job.setUpdatedAt(LocalDateTime.now());
        jobMapper.updateById(job);
    }

    private void fail(TournamentImportJob job, String errorCode) {
        updateStatus(job, TournamentImportJob.STATUS_FAILED, errorCode);
    }

    private void checkDailyQuota(String userId) {
        Integer daily = llmProperties.getQuota().getDailyParsePerUser();
        if (daily == null || daily <= 0) {
            return;
        }
        LocalDateTime dayStart = LocalDate.now().atStartOfDay();
        Long used = jobMapper.selectCount(new QueryWrapper<TournamentImportJob>()
                .eq("user_id", userId)
                .ge("created_at", dayStart));
        if (used != null && used >= daily) {
            throw new TooManyRequestsException("今日解析次数已用完（每日 " + daily + " 次），请明天再试");
        }
    }

    /**
     * 全局每日任务上限（全体用户合计）：防开放注册下注册无限账号绕过每用户配额无限消耗 LLM。
     * {@code daily-global-jobs} 为 null 或 ≤0 时直接返回（不限制）。
     */
    private void checkGlobalDailyQuota() {
        Integer limit = llmProperties.getQuota().getDailyGlobalJobs();
        if (limit == null || limit <= 0) {
            return;
        }
        LocalDateTime dayStart = LocalDate.now().atStartOfDay();
        Long used = jobMapper.selectCount(new QueryWrapper<TournamentImportJob>()
                .ge("created_at", dayStart));
        if (used != null && used >= limit) {
            throw new TooManyRequestsException("今日 AI 解析总量已达上限（每日 " + limit + " 次），请明天再试");
        }
    }

    private boolean llmConfigured(ParsedDocument document) {
        if (!llmProperties.getPrimaryProvider().isConfigured()) {
            return false;
        }
        // 非 PDF_SCAN 需主力+交叉双模型（crosscheck=none 时不要求交叉配置）；扫描页（P2）不交叉
        return document.getDocType() == ParsedDocument.DocType.PDF_SCAN
                || !llmProperties.isCrossCheckEnabled()
                || llmProperties.getCrossCheckProvider().isConfigured();
    }

    private Path filePath(TournamentImportJob job) {
        String ext = extension(job.getFileName());
        return filePath(job.getId(), ext.isEmpty() ? "bin" : ext);
    }

    /**
     * 文件落地约定（过期清理按同规则删除）：
     * 首文件 {storageDirectory}/{jobId}{ext}（单文件路径与既有完全一致）；
     * 第 i(≥1) 个 {storageDirectory}/{jobId}_{i}{ext}。多文件另存 {jobId}.manifest 记录完整文件名。
     */
    public Path filePath(long jobId, String ext) {
        return Path.of(importProperties.getStorageDirectory())
                .toAbsolutePath()
                .normalize()
                .resolve(jobId + "." + ext);
    }

    public Path filePath(long jobId, int index, String ext) {
        if (index <= 0) {
            return filePath(jobId, ext);
        }
        return Path.of(importProperties.getStorageDirectory())
                .toAbsolutePath()
                .normalize()
                .resolve(jobId + "_" + index + "." + ext);
    }

    /** 多文件 manifest 路径（单文件不写） */
    public Path manifestPath(long jobId) {
        return Path.of(importProperties.getStorageDirectory())
                .toAbsolutePath()
                .normalize()
                .resolve(jobId + ".manifest");
    }

    private void writeManifest(long jobId, List<String> names) throws IOException {
        Path manifest = manifestPath(jobId);
        Files.createDirectories(manifest.getParent());
        Files.write(manifest, names, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
    }

    /** 解析/清理用完整文件名列表：多文件读 manifest，单文件回退 file_name（保持旧行为） */
    private List<String> storedFileNames(TournamentImportJob job) {
        Path manifest = manifestPath(job.getId());
        if (Files.exists(manifest)) {
            try {
                List<String> names = Files.readAllLines(manifest);
                if (!names.isEmpty()) {
                    return names;
                }
            } catch (IOException e) {
                log.warn("import_manifest_read_failed jobId={}", job.getId(), e);
            }
        }
        return StrUtil.isBlank(job.getFileName()) ? List.of() : List.of(job.getFileName());
    }

    private void deleteStoredFiles(long jobId, List<UploadFile> uploads) {
        for (UploadFile upload : uploads) {
            try {
                Files.deleteIfExists(filePath(jobId, upload.index(), upload.ext()));
            } catch (IOException ignored) {
                // 清理失败不覆盖原始错误
            }
        }
        try {
            Files.deleteIfExists(manifestPath(jobId));
        } catch (IOException ignored) {
            // 同上
        }
    }

    private long maxFileBytes() {
        return parseOptionsOf(llmProperties).effectiveMaxFileBytes();
    }

    /**
     * 解析配额（job25/26 修复）：yml/env {@code llm.quota.max-pages / max-file-mb} 非空且合法时生效；
     * {@link LlmProperties.Quota} 字段默认 120 页 / 20MB（2026-11-19 产品决策），
     * 非法值(<=0)回落 {@link DocumentParseService} 的 MAX_PDF_PAGES=60 页 / 20MB 解析层硬兜底
     * （{@link ParseOptions#defaults()} 口径）。包内可见供测试断言。
     */
    static ParseOptions parseOptionsOf(LlmProperties properties) {
        LlmProperties.Quota quota = properties == null ? null : properties.getQuota();
        int maxPages = quota == null || quota.getMaxPages() == null ? 0 : quota.getMaxPages();
        int maxFileMb = quota == null || quota.getMaxFileMb() == null ? 0 : quota.getMaxFileMb();
        return ParseOptions.configured(maxPages, maxFileMb);
    }

    private TournamentImportJobVO toVO(TournamentImportJob job) {
        TournamentImportJobVO vo = new TournamentImportJobVO();
        vo.setId(job.getId());
        vo.setStatus(job.getStatus());
        vo.setDocType(job.getDocType());
        vo.setFileName(job.getFileName());
        vo.setPageCount(job.getPageCount());
        vo.setErrorCode(job.getErrorCode());
        TournamentImportDraft draft = draftMapper.selectOne(new QueryWrapper<TournamentImportDraft>()
                .eq("job_id", job.getId())
                .last("LIMIT 1"));
        if (draft != null) {
            vo.setDraftId(draft.getId());
        }
        vo.setCreatedAt(format(job.getCreatedAt()));
        vo.setUpdatedAt(format(job.getUpdatedAt()));
        return vo;
    }

    private static String format(LocalDateTime time) {
        return time == null ? null : time.format(DATETIME_FORMATTER);
    }

    private static String extension(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String docTypeOf(String ext) {
        return switch (ext) {
            case "pdf" -> TournamentImportJob.DOC_TYPE_PDF;
            case "docx" -> "DOCX";
            default -> TournamentImportJob.DOC_TYPE_XLSX;
        };
    }

    private static String docTypeOfParsed(ParsedDocument.DocType docType) {
        return switch (docType) {
            case PDF_TEXT, PDF_SCAN -> TournamentImportJob.DOC_TYPE_PDF;
            case DOCX -> "DOCX";
            case EXCEL -> TournamentImportJob.DOC_TYPE_XLSX;
        };
    }

    /** 主力/交叉 profile 的 model 标识写入历史列 model_gl/model_ds（crosscheck=none 时为 null） */
    private static String modelOf(LlmProperties.Provider provider) {
        return provider == null ? null : truncate(provider.getModel(), 64);
    }

    private static String displayName(Draft.DivisionDraft division) {
        if (division == null || division.getName() == null || division.getName().getValue() == null) {
            return "未命名组别";
        }
        String name = division.getName().getValue().trim();
        return name.isEmpty() ? "未命名组别" : truncate(name, 64);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String sha256Hex(byte[] content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256 实现", e);
        }
    }

    @PreDestroy
    void shutdownExecutor() {
        executor.shutdown();
    }
}
