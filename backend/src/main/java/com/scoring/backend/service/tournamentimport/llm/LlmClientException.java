package com.scoring.backend.service.tournamentimport.llm;

/**
 * LLM 传输层异常：HTTP 状态码 4xx（不重试直接抛出）、重试耗尽、响应协议异常等。
 * statusCode 为 null 表示非 HTTP 状态错误（如重试耗尽后的超时/IO、响应解析失败）。
 */
public class LlmClientException extends RuntimeException {

    private final Integer statusCode;

    public LlmClientException(String message) {
        super(message);
        this.statusCode = null;
    }

    public LlmClientException(String message, Throwable cause) {
        super(message, cause);
        this.statusCode = null;
    }

    public LlmClientException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    public LlmClientException(int statusCode, String message, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    /** HTTP 状态码；非 HTTP 状态错误时为 null */
    public Integer getStatusCode() {
        return statusCode;
    }
}
