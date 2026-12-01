package com.scoring.backend.domain.vo;

/** 运维列表通用分页信封：{ total, page, size, items } */
public class OpsPageVO<T> {

    private long total;
    private long page;
    private long size;
    private java.util.List<T> items;

    public static <T> OpsPageVO<T> of(long total, long page, long size, java.util.List<T> items) {
        OpsPageVO<T> vo = new OpsPageVO<>();
        vo.total = total;
        vo.page = page;
        vo.size = size;
        vo.items = items == null ? java.util.List.of() : items;
        return vo;
    }

    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }
    public long getPage() { return page; }
    public void setPage(long page) { this.page = page; }
    public long getSize() { return size; }
    public void setSize(long size) { this.size = size; }
    public java.util.List<T> getItems() { return items; }
    public void setItems(java.util.List<T> items) { this.items = items; }
}
