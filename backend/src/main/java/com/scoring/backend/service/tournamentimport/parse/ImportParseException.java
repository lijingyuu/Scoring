package com.scoring.backend.service.tournamentimport.parse;

/**
 * 解析层确定性失败（格式不支持 / 大小页数超限 / 内容损坏）。errorCode 取值稳定、
 * 供 API 层直接透出给前端：FILE_TOO_LARGE / TOO_MANY_PAGES / UNSUPPORTED_DOC /
 * UNSUPPORTED_FORMAT / EMPTY_FILE / PARSE_FAILED。
 *
 * <p>运行时异常：解析层在异步 job 内调用，统一由调用方兜底捕获落 FAILED。</p>
 */
public class ImportParseException extends RuntimeException {

    private final String errorCode;

    public ImportParseException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ImportParseException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
