package com.scoring.backend.service.tournamentimport.llm;

/**
 * LLM 调用全量返回：内容 + token usage（响应 usage 字段）+ 思考模型诊断信息。
 * usage 用于每次调用的成本记录，缺失时为 0。
 *
 * <p>{@code finishReason} / {@code reasoningContent} 来自思考型厂家（GLM-5.3-Flash 等）响应里的
 * {@code choices[0].finish_reason} 与 {@code choices[0].message.reasoning_content}：二者只用于
 * <b>诊断与日志</b>，{@code reasoning_content} 永不作为正文返回（它不是待解析的 JSON）。
 * 缺失时为 {@code null}。</p>
 */
public final class LlmResponse {

    private final String content;
    private final int promptTokens;
    private final int completionTokens;
    private final String finishReason;
    private final String reasoningContent;

    public LlmResponse(String content, int promptTokens, int completionTokens) {
        this(content, promptTokens, completionTokens, null, null);
    }

    public LlmResponse(String content, int promptTokens, int completionTokens,
                        String finishReason, String reasoningContent) {
        this.content = content;
        this.promptTokens = promptTokens;
        this.completionTokens = completionTokens;
        this.finishReason = finishReason;
        this.reasoningContent = reasoningContent;
    }

    public String getContent() {
        return content;
    }

    public int getPromptTokens() {
        return promptTokens;
    }

    public int getCompletionTokens() {
        return completionTokens;
    }

    /** {@code choices[0].finish_reason}：{@code length} = 被 max_tokens 截断；缺失为 null */
    public String getFinishReason() {
        return finishReason;
    }

    /** 思考模型的推理内容（仅诊断用，不参与业务解析） */
    public String getReasoningContent() {
        return reasoningContent;
    }

    public int getReasoningChars() {
        return reasoningContent == null ? 0 : reasoningContent.length();
    }

    /** 正文是否为空白（null / 0 字符 / 全空白）——JSON 模式下这是「推理吃满输出预算」的签名 */
    public boolean isContentBlank() {
        return content == null || content.isBlank();
    }

    @Override
    public String toString() {
        return "LlmResponse{contentLength=" + (content == null ? 0 : content.length())
                + ", promptTokens=" + promptTokens + ", completionTokens=" + completionTokens
                + ", finishReason=" + finishReason + ", reasoningChars=" + getReasoningChars() + '}';
    }
}
