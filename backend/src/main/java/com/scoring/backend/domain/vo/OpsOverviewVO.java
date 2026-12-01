package com.scoring.backend.domain.vo;

import java.util.List;
import java.util.Map;

/** 运维总览（契约 B-Matches overview）：全库计数 + 最近 10 条审计 */
public class OpsOverviewVO {

    /** app_user 总数 */
    private Long users;
    /** tournament 总数 */
    private Long tournaments;
    /** 按 status 分组（"0"/"1"/"2"，缺的键补 0） */
    private Map<String, Long> tournamentsByStatus;
    /** archived=1 的赛事数 */
    private Long archivedTournaments;
    /** match_record 总数 */
    private Long matches;
    /** tournament_import_job 当日（自然日 0 点起）条数 */
    private Long aiJobsToday;
    private Long aiJobsTotal;
    /** ai_import_enabled=1 且（无到期 或 到期在 now 之后）的用户数 */
    private Long enabledAiUsers;
    /** 最近 10 条审计（id 倒序），复用 B1 的 OpsAuditLogVO */
    private List<OpsAuditLogVO> recentAudits;

    public Long getUsers() { return users; }
    public void setUsers(Long users) { this.users = users; }
    public Long getTournaments() { return tournaments; }
    public void setTournaments(Long tournaments) { this.tournaments = tournaments; }
    public Map<String, Long> getTournamentsByStatus() { return tournamentsByStatus; }
    public void setTournamentsByStatus(Map<String, Long> tournamentsByStatus) { this.tournamentsByStatus = tournamentsByStatus; }
    public Long getArchivedTournaments() { return archivedTournaments; }
    public void setArchivedTournaments(Long archivedTournaments) { this.archivedTournaments = archivedTournaments; }
    public Long getMatches() { return matches; }
    public void setMatches(Long matches) { this.matches = matches; }
    public Long getAiJobsToday() { return aiJobsToday; }
    public void setAiJobsToday(Long aiJobsToday) { this.aiJobsToday = aiJobsToday; }
    public Long getAiJobsTotal() { return aiJobsTotal; }
    public void setAiJobsTotal(Long aiJobsTotal) { this.aiJobsTotal = aiJobsTotal; }
    public Long getEnabledAiUsers() { return enabledAiUsers; }
    public void setEnabledAiUsers(Long enabledAiUsers) { this.enabledAiUsers = enabledAiUsers; }
    public List<OpsAuditLogVO> getRecentAudits() { return recentAudits; }
    public void setRecentAudits(List<OpsAuditLogVO> recentAudits) { this.recentAudits = recentAudits; }
}
