package com.scoring.backend.domain.vo;

/** 运维恢复结果（契约 B-Tournaments POST /trash/{snapshotId}/restore） */
public class OpsRestoreResultVO {

    private long restoredRows;

    public OpsRestoreResultVO() {
    }

    public OpsRestoreResultVO(long restoredRows) {
        this.restoredRows = restoredRows;
    }

    public long getRestoredRows() { return restoredRows; }
    public void setRestoredRows(long restoredRows) { this.restoredRows = restoredRows; }
}
