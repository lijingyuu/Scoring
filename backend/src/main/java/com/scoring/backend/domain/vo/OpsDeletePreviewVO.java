package com.scoring.backend.domain.vo;

import java.util.List;

/** 运维删除预览（契约 B-Tournaments delete-preview）：tables 按契约「删除赛事：表顺序」排列 */
public class OpsDeletePreviewVO {

    private String tournamentId;
    private String name;
    private Integer status;
    private long lockedMatchCount;
    private List<TableCount> tables;
    private long totalRows;

    /** 单表将删行数；delete 成功响应与审计 summary 复用同一结构 */
    public static class TableCount {

        private String table;
        private long count;

        public TableCount() {
        }

        public TableCount(String table, long count) {
            this.table = table;
            this.count = count;
        }

        public String getTable() { return table; }
        public void setTable(String table) { this.table = table; }
        public long getCount() { return count; }
        public void setCount(long count) { this.count = count; }
    }

    public String getTournamentId() { return tournamentId; }
    public void setTournamentId(String tournamentId) { this.tournamentId = tournamentId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public long getLockedMatchCount() { return lockedMatchCount; }
    public void setLockedMatchCount(long lockedMatchCount) { this.lockedMatchCount = lockedMatchCount; }
    public List<TableCount> getTables() { return tables; }
    public void setTables(List<TableCount> tables) { this.tables = tables; }
    public long getTotalRows() { return totalRows; }
    public void setTotalRows(long totalRows) { this.totalRows = totalRows; }
}
