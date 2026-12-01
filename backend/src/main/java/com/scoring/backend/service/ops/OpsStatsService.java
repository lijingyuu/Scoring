package com.scoring.backend.service.ops;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.OpsAuditLog;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.domain.vo.OpsAuditLogVO;
import com.scoring.backend.domain.vo.OpsOverviewVO;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.OpsAuditLogMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.UserMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 运维总览（/api/v1/ops/stats/overview，契约 B-Matches overview 组）：全库只读计数 + 最近 10 条审计。
 * 全部走 selectCount / 小表 LIMIT 查询，无写操作。
 */
@Service
public class OpsStatsService {

    private final UserMapper userMapper;
    private final TournamentMapper tournamentMapper;
    private final MatchRecordMapper matchRecordMapper;
    private final TournamentImportJobMapper jobMapper;
    private final OpsAuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;

    public OpsStatsService(UserMapper userMapper,
                           TournamentMapper tournamentMapper,
                           MatchRecordMapper matchRecordMapper,
                           TournamentImportJobMapper jobMapper,
                           OpsAuditLogMapper auditLogMapper,
                           ObjectMapper objectMapper) {
        this.userMapper = userMapper;
        this.tournamentMapper = tournamentMapper;
        this.matchRecordMapper = matchRecordMapper;
        this.jobMapper = jobMapper;
        this.auditLogMapper = auditLogMapper;
        this.objectMapper = objectMapper;
    }

    public OpsOverviewVO overview() {
        OpsOverviewVO vo = new OpsOverviewVO();
        vo.setUsers(userMapper.selectCount(null));
        vo.setTournaments(tournamentMapper.selectCount(null));
        vo.setTournamentsByStatus(tournamentsByStatus());
        vo.setArchivedTournaments(tournamentMapper.selectCount(
                new QueryWrapper<Tournament>().eq("archived", true)));
        vo.setMatches(matchRecordMapper.selectCount(null));
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();
        vo.setAiJobsToday(jobMapper.selectCount(
                new LambdaQueryWrapper<TournamentImportJob>()
                        .ge(TournamentImportJob::getCreatedAt, todayStart)));
        vo.setAiJobsTotal(jobMapper.selectCount(null));
        // 与 OpsUserService.appendAiImportFilter 同口径：enabled=1 且（无到期 或 到期在 now 之后）
        vo.setEnabledAiUsers(userMapper.selectCount(
                new LambdaQueryWrapper<User>()
                        .eq(User::getAiImportEnabled, true)
                        .and(w -> w.isNull(User::getAiImportExpiresAt)
                                .or().gt(User::getAiImportExpiresAt, LocalDateTime.now()))));
        vo.setRecentAudits(recentAudits());
        return vo;
    }

    /** 按 status 分组计数；契约固定键 "0"/"1"/"2"，缺的补 0 */
    private Map<String, Long> tournamentsByStatus() {
        Map<String, Long> result = new LinkedHashMap<>();
        for (String key : List.of("0", "1", "2")) {
            result.put(key, 0L);
        }
        for (Tournament tournament : tournamentMapper.selectList(
                new QueryWrapper<Tournament>().select("status"))) {
            Integer status = tournament.getStatus();
            if (status != null) {
                result.merge(String.valueOf(status), 1L, Long::sum);
            }
        }
        return result;
    }

    /** 最近 10 条审计（id 倒序）；summary 解析失败静默给 null，不让脏数据拖垮总览 */
    private List<OpsAuditLogVO> recentAudits() {
        LambdaQueryWrapper<OpsAuditLog> wrapper = new LambdaQueryWrapper<OpsAuditLog>()
                .orderByDesc(OpsAuditLog::getId)
                .last("LIMIT 10");
        List<OpsAuditLogVO> items = new ArrayList<>();
        for (OpsAuditLog log : auditLogMapper.selectList(wrapper)) {
            OpsAuditLogVO vo = new OpsAuditLogVO();
            vo.setId(log.getId());
            vo.setAdminUsername(log.getAdminUsername());
            vo.setAction(log.getAction());
            vo.setTargetType(log.getTargetType());
            vo.setTargetId(log.getTargetId());
            vo.setSummary(parseSummary(log.getSummaryJson()));
            vo.setSnapshotPath(log.getSnapshotPath());
            vo.setResult(log.getResult());
            vo.setClientIp(log.getClientIp());
            vo.setCreatedAt(OpsImportQueryService.format(log.getCreatedAt()));
            items.add(vo);
        }
        return items;
    }

    private JsonNode parseSummary(String summaryJson) {
        if (StrUtil.isBlank(summaryJson)) {
            return null;
        }
        try {
            return objectMapper.readTree(summaryJson);
        } catch (Exception e) {
            return null;
        }
    }
}
