package com.scoring.backend.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.domain.vo.TournamentImportDraftDetailVO;
import com.scoring.backend.domain.vo.TournamentImportDraftSummaryVO;
import com.scoring.backend.domain.vo.TournamentImportJobVO;
import com.scoring.backend.security.AuthGuard;
import com.scoring.backend.service.tournamentimport.DraftConverter;
import com.scoring.backend.service.tournamentimport.job.ImportDraftService;
import com.scoring.backend.service.tournamentimport.job.ImportJobService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * AI 秩序册一键建赛导入端点（实施方案 §7 六端点）。鉴权与既有 TournamentController 对齐：
 * 统一走 AuthGuard.requireUserId()，未登录 401。
 */
@RestController
@RequestMapping("/api/v1/tournament-import")
public class TournamentImportController {

    private final ImportJobService jobService;
    private final ImportDraftService draftService;
    private final AuthGuard authGuard;

    public TournamentImportController(ImportJobService jobService,
                                      ImportDraftService draftService,
                                      AuthGuard authGuard) {
        this.jobService = jobService;
        this.draftService = draftService;
        this.authGuard = authGuard;
    }

    /**
     * 上传秩序册并创建解析任务（consent 必须为 true）。
     * 多文件：files（1~3 个，新增）；单文件兼容旧字段名 file（files 非空时优先 files）。
     */
    @PostMapping("/jobs")
    public ApiResponse<TournamentImportJobVO> createJob(
            @RequestParam(value = "files", required = false) MultipartFile[] files,
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "consent", required = false, defaultValue = "false") boolean consent) {
        String userId = authGuard.requireUserId();
        return ApiResponse.ok(jobService.createJob(userId, mergeUploads(files, file), consent));
    }

    private static List<MultipartFile> mergeUploads(MultipartFile[] files, MultipartFile file) {
        if (files != null && files.length > 0) {
            return List.of(files);
        }
        return file == null ? List.of() : List.of(file);
    }

    /** 任务状态轮询 */
    @GetMapping("/jobs/{id}")
    public ApiResponse<TournamentImportJobVO> getJob(@PathVariable("id") long id) {
        String userId = authGuard.requireUserId();
        return ApiResponse.ok(jobService.getJob(userId, id));
    }

    /** 我的草稿列表 */
    @GetMapping("/drafts")
    public ApiResponse<List<TournamentImportDraftSummaryVO>> listDrafts() {
        String userId = authGuard.requireUserId();
        return ApiResponse.ok(draftService.listDrafts(userId));
    }

    /** 草稿详情（中间 Schema JSON + 待处理映射失败项） */
    @GetMapping("/drafts/{id}")
    public ApiResponse<TournamentImportDraftDetailVO> getDraft(@PathVariable("id") long id) {
        String userId = authGuard.requireUserId();
        return ApiResponse.ok(draftService.getDraft(userId, id));
    }

    /** 复核页增量保存（整份中间 Schema 覆盖） */
    @PutMapping("/drafts/{id}")
    public ApiResponse<Void> saveDraft(@PathVariable("id") long id, @RequestBody JsonNode draft) {
        String userId = authGuard.requireUserId();
        draftService.saveDraft(userId, id, draft);
        return ApiResponse.ok();
    }

    /** 提交建赛：直调 createTournament，成功回填 submitted_tournament_id */
    @PostMapping("/drafts/{id}/submit")
    public ApiResponse<Map<String, Object>> submit(@PathVariable("id") long id,
                                                   @RequestBody(required = false) DraftConverter.SubmitOptions options) {
        String userId = authGuard.requireUserId();
        return ApiResponse.ok(draftService.submit(userId, id, options));
    }
}
