package com.scoring.backend.service.tournamentimport.llm;

/**
 * LLM 厂商未配置（api-key/base-url/model 缺失）时抛出。
 * 调用方据此给用户「功能未开通」提示，而不是当作系统故障。
 */
public class LlmNotConfiguredException extends LlmClientException {

    public LlmNotConfiguredException(String message) {
        super(message);
    }
}
