package com.scoring.backend.domain.vo;

/** 运维比赛列表项（契约 B-Matches）；canReset/resetBlockReason 与 MatchSettlementService 重开守卫同口径 */
public class OpsMatchListItemVO {

    private String id;
    private String divisionId;
    private String divisionName;
    /** 0 小组 / 1 淘汰 / 2 团体子场（match_record.stage_type） */
    private Integer stageType;
    /** 0 普通 / 1 季军赛（match_record.match_role） */
    private Integer matchRole;
    private Integer status;
    /** 可读轮次描述（如「决赛」「第 1 轮」「季军赛」），无则 null */
    private String round;
    private String leftPlayerName;
    private String rightPlayerName;
    private String winnerId;
    private String scoreDisplay;
    private Integer leftGameWins;
    private Integer rightGameWins;
    private String nextMatchId;
    private String loserNextMatchId;
    /** 仅在执裁锁有效时返回持锁人，过期锁给 null（判活口径与 MatchLockService.isLockActive 一致） */
    private String lockedByUserId;
    private Boolean canReset;
    /** 不能重置时的原因，可 null */
    private String resetBlockReason;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getDivisionId() { return divisionId; }
    public void setDivisionId(String divisionId) { this.divisionId = divisionId; }
    public String getDivisionName() { return divisionName; }
    public void setDivisionName(String divisionName) { this.divisionName = divisionName; }
    public Integer getStageType() { return stageType; }
    public void setStageType(Integer stageType) { this.stageType = stageType; }
    public Integer getMatchRole() { return matchRole; }
    public void setMatchRole(Integer matchRole) { this.matchRole = matchRole; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public String getRound() { return round; }
    public void setRound(String round) { this.round = round; }
    public String getLeftPlayerName() { return leftPlayerName; }
    public void setLeftPlayerName(String leftPlayerName) { this.leftPlayerName = leftPlayerName; }
    public String getRightPlayerName() { return rightPlayerName; }
    public void setRightPlayerName(String rightPlayerName) { this.rightPlayerName = rightPlayerName; }
    public String getWinnerId() { return winnerId; }
    public void setWinnerId(String winnerId) { this.winnerId = winnerId; }
    public String getScoreDisplay() { return scoreDisplay; }
    public void setScoreDisplay(String scoreDisplay) { this.scoreDisplay = scoreDisplay; }
    public Integer getLeftGameWins() { return leftGameWins; }
    public void setLeftGameWins(Integer leftGameWins) { this.leftGameWins = leftGameWins; }
    public Integer getRightGameWins() { return rightGameWins; }
    public void setRightGameWins(Integer rightGameWins) { this.rightGameWins = rightGameWins; }
    public String getNextMatchId() { return nextMatchId; }
    public void setNextMatchId(String nextMatchId) { this.nextMatchId = nextMatchId; }
    public String getLoserNextMatchId() { return loserNextMatchId; }
    public void setLoserNextMatchId(String loserNextMatchId) { this.loserNextMatchId = loserNextMatchId; }
    public String getLockedByUserId() { return lockedByUserId; }
    public void setLockedByUserId(String lockedByUserId) { this.lockedByUserId = lockedByUserId; }
    public Boolean getCanReset() { return canReset; }
    public void setCanReset(Boolean canReset) { this.canReset = canReset; }
    public String getResetBlockReason() { return resetBlockReason; }
    public void setResetBlockReason(String resetBlockReason) { this.resetBlockReason = resetBlockReason; }
}
