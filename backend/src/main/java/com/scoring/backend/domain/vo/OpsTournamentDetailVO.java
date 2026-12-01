package com.scoring.backend.domain.vo;

import java.util.List;

/** 运维赛事详情（契约 B-Tournaments）：列表项全部字段 + 锁/授权/草稿计数 + 组别摘要 */
public class OpsTournamentDetailVO extends OpsTournamentListItemVO {

    private long lockedMatchCount;
    private long refereeGrantCount;
    private long importDraftCount;
    private List<OpsDivisionSummaryVO> divisions;

    public long getLockedMatchCount() { return lockedMatchCount; }
    public void setLockedMatchCount(long lockedMatchCount) { this.lockedMatchCount = lockedMatchCount; }
    public long getRefereeGrantCount() { return refereeGrantCount; }
    public void setRefereeGrantCount(long refereeGrantCount) { this.refereeGrantCount = refereeGrantCount; }
    public long getImportDraftCount() { return importDraftCount; }
    public void setImportDraftCount(long importDraftCount) { this.importDraftCount = importDraftCount; }
    public List<OpsDivisionSummaryVO> getDivisions() { return divisions; }
    public void setDivisions(List<OpsDivisionSummaryVO> divisions) { this.divisions = divisions; }
}
