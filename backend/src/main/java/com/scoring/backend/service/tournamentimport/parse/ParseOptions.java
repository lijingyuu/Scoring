package com.scoring.backend.service.tournamentimport.parse;

/**
 * 解析配额选项（两个用途：① 产品路径把 {@code llm.quota.*} 配置接进来；② 评测/标注旁路放开产品上限）。
 *
 * <p><b>产品路径</b>：{@code ImportJobService} 用 {@link #configured(int, int)} 传入
 * {@code LlmProperties.quota.maxPages / maxFileMb}（yml {@code llm.quota.max-pages / max-file-mb}，
 * 默认 60 页 / 20MB）；两项未配置或非法值（{@code <=0}）时回落 {@link #defaults()} 的
 * {@link DocumentParseService#MAX_PDF_PAGES} / {@link DocumentParseService#MAX_FILE_BYTES}，
 * 语义与接线前逐字一致。两参 {@link DocumentParseService#parse(byte[], String)} 仍等价
 * {@link #defaults()}（评测工具与任何未配置调用方的兜底）。</p>
 *
 * <p><b>旁路</b>：{@link #unlimited()} 仅限 {@code backend/src/test} 下的评测工具使用，
 * 产品代码不得传该值。</p>
 */
public final class ParseOptions {

    private static final ParseOptions DEFAULTS = new ParseOptions(true, 0, 0);
    private static final ParseOptions UNLIMITED = new ParseOptions(false, 0, 0);

    private final boolean enforceCaps;
    private final int maxPages;
    private final int maxFileMb;

    /**
     * @param enforceCaps 是否启用配额（文件大小 + PDF 页数）
     * @param maxPages    页数上限覆写；&lt;= 0 表示沿用 {@link DocumentParseService#MAX_PDF_PAGES}，
     *                    仅在 enforceCaps=true 时生效
     */
    public ParseOptions(boolean enforceCaps, int maxPages) {
        this(enforceCaps, maxPages, 0);
    }

    /**
     * @param enforceCaps 是否启用配额（文件大小 + PDF 页数）
     * @param maxPages    页数上限覆写；&lt;= 0 表示沿用 {@link DocumentParseService#MAX_PDF_PAGES}，
     *                    仅在 enforceCaps=true 时生效
     * @param maxFileMb   单文件大小上限（MB）覆写；&lt;= 0 表示沿用
     *                    {@link DocumentParseService#MAX_FILE_BYTES}，仅在 enforceCaps=true 时生效
     */
    public ParseOptions(boolean enforceCaps, int maxPages, int maxFileMb) {
        this.enforceCaps = enforceCaps;
        this.maxPages = maxPages;
        this.maxFileMb = maxFileMb;
    }

    /** 产品默认：启用 20MB / 60 页上限（配置缺省时的兜底口径，与接线前完全一致） */
    public static ParseOptions defaults() {
        return DEFAULTS;
    }

    /**
     * 产品路径：启用配额，上限取 {@code llm.quota.max-pages / max-file-mb} 的生效值。
     * 非法值（{@code <=0}）逐项回落 {@link #defaults()} 的 60 页 / 20MB。
     */
    public static ParseOptions configured(int maxPages, int maxFileMb) {
        return new ParseOptions(true, Math.max(0, maxPages), Math.max(0, maxFileMb));
    }

    /** 评测旁路：关闭文件大小与页数上限（调用方自行做防呆上限） */
    public static ParseOptions unlimited() {
        return UNLIMITED;
    }

    public boolean isEnforceCaps() {
        return enforceCaps;
    }

    public int getMaxPages() {
        return maxPages;
    }

    public int getMaxFileMb() {
        return maxFileMb;
    }

    /** 实际生效的页数上限：覆写值优先，否则 60 */
    public int effectivePageLimit() {
        return maxPages > 0 ? maxPages : DocumentParseService.MAX_PDF_PAGES;
    }

    /** 实际生效的单文件大小上限（字节）：覆写值优先，否则 20MB */
    public long effectiveMaxFileBytes() {
        return maxFileMb > 0 ? maxFileMb * 1024L * 1024L : DocumentParseService.MAX_FILE_BYTES;
    }

    @Override
    public String toString() {
        return "ParseOptions{enforceCaps=" + enforceCaps + ", maxPages=" + maxPages
                + ", maxFileMb=" + maxFileMb + '}';
    }
}
