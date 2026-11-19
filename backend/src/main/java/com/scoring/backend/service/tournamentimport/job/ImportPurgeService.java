package com.scoring.backend.service.tournamentimport.job;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.scoring.backend.config.ImportProperties;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * 草稿过期清理（实施方案 §7 合规）：EDITING 且 expires_at 已过的草稿置 EXPIRED，
 * 并物理删除 data/import/{jobId}{ext}。只处理 EDITING——SUBMITTED 保留提交轨迹。
 */
@Service
public class ImportPurgeService {

    private static final Logger log = LoggerFactory.getLogger(ImportPurgeService.class);

    private final TournamentImportDraftMapper draftMapper;
    private final TournamentImportJobMapper jobMapper;
    private final ImportProperties importProperties;

    public ImportPurgeService(TournamentImportDraftMapper draftMapper,
                              TournamentImportJobMapper jobMapper,
                              ImportProperties importProperties) {
        this.draftMapper = draftMapper;
        this.jobMapper = jobMapper;
        this.importProperties = importProperties;
    }

    /**
     * 执行一次清理，返回置为 EXPIRED 的草稿数（便于运维日志与测试断言）。
     */
    public int purgeExpired() {
        List<TournamentImportDraft> expired = draftMapper.selectList(new QueryWrapper<TournamentImportDraft>()
                .eq("status", TournamentImportDraft.STATUS_EDITING)
                .lt("expires_at", LocalDateTime.now()));
        int purged = 0;
        for (TournamentImportDraft draft : expired) {
            draft.setStatus(TournamentImportDraft.STATUS_EXPIRED);
            draft.setUpdatedAt(LocalDateTime.now());
            draftMapper.updateById(draft);
            deleteImportFile(draft);
            purged++;
        }
        if (purged > 0) {
            log.info("import_draft_purged count={}", purged);
        }
        return purged;
    }

    private void deleteImportFile(TournamentImportDraft draft) {
        TournamentImportJob job = jobMapper.selectById(draft.getJobId());
        if (job == null) {
            return;
        }
        Path base = Path.of(importProperties.getStorageDirectory()).toAbsolutePath().normalize();
        Path manifest = base.resolve(job.getId() + ".manifest");
        if (Files.exists(manifest)) {
            try {
                List<String> names = Files.readAllLines(manifest);
                for (int i = 0; i < names.size(); i++) {
                    deleteQuietly(job.getId(), base.resolve(storageName(job.getId(), i, extension(names.get(i)))));
                }
            } catch (IOException e) {
                log.error("import_manifest_read_failed jobId={} path={}", job.getId(), manifest, e);
            }
            deleteQuietly(job.getId(), manifest);
            return;
        }
        String ext = extension(job.getFileName());
        if (ext.isEmpty()) {
            return;
        }
        deleteQuietly(job.getId(), base.resolve(storageName(job.getId(), 0, ext)));
    }

    /** 与 ImportJobService.filePath 约定一致：首文件 {id}{ext}，其余 {id}_{i}{ext} */
    private static String storageName(long jobId, int index, String ext) {
        String safeExt = ext == null || ext.isEmpty() ? "bin" : ext;
        return index <= 0 ? jobId + "." + safeExt : jobId + "_" + index + "." + safeExt;
    }

    private void deleteQuietly(long jobId, Path path) {
        try {
            boolean deleted = Files.deleteIfExists(path);
            if (!deleted) {
                log.warn("import_file_missing jobId={} path={}", jobId, path);
            }
        } catch (IOException e) {
            log.error("import_file_delete_failed jobId={} path={}", jobId, path, e);
        }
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
}
