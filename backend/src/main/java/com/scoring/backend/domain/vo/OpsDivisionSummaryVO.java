package com.scoring.backend.domain.vo;

/** 运维赛事详情里的组别摘要（契约 B-Tournaments divisions 项） */
public class OpsDivisionSummaryVO {

    private String id;
    private String name;
    private Integer sortOrder;
    private Integer status;
    private long playerCount;
    private long matchCount;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public long getPlayerCount() { return playerCount; }
    public void setPlayerCount(long playerCount) { this.playerCount = playerCount; }
    public long getMatchCount() { return matchCount; }
    public void setMatchCount(long matchCount) { this.matchCount = matchCount; }
}
