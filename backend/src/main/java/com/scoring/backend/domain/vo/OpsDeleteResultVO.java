package com.scoring.backend.domain.vo;

import java.util.List;

/** 运维删除赛事结果（契约 B-Tournaments DELETE）：snapshotId 供回收站恢复 */
public class OpsDeleteResultVO {

    private Long snapshotId;
    private long rowCount;
    private List<OpsDeletePreviewVO.TableCount> tables;

    public Long getSnapshotId() { return snapshotId; }
    public void setSnapshotId(Long snapshotId) { this.snapshotId = snapshotId; }
    public long getRowCount() { return rowCount; }
    public void setRowCount(long rowCount) { this.rowCount = rowCount; }
    public List<OpsDeletePreviewVO.TableCount> getTables() { return tables; }
    public void setTables(List<OpsDeletePreviewVO.TableCount> tables) { this.tables = tables; }
}
