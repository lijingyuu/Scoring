package com.scoring.backend.domain.vo;

/** 运维比赛重置结果（契约 B-Matches）：status 从库读回，重置成功恒为 0 */
public class OpsResetResultVO {

    private String matchId;
    private Integer status;

    public String getMatchId() { return matchId; }
    public void setMatchId(String matchId) { this.matchId = matchId; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
}
