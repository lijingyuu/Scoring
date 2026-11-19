package com.scoring.backend.service.tournamentimport.job;

import com.scoring.backend.config.LlmProperties;
import com.scoring.backend.service.tournamentimport.extract.ExtractionOrchestrator;
import com.scoring.backend.service.tournamentimport.extract.ExtractionResult;
import com.scoring.backend.service.tournamentimport.llm.LlmChatClient;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;
import org.springframework.stereotype.Component;

/**
 * 生产实现：ExtractionOrchestrator 实例持有调用计数，非线程安全，故每个任务新建一个。
 * 主力/交叉模型槽位（primary/crosscheck）来自 LlmProperties，按名查厂家预设池。
 */
@Component
public class DefaultExtractionRunner implements ExtractionRunner {

    private final LlmChatClient chatClient;
    private final LlmProperties llmProperties;

    public DefaultExtractionRunner(LlmChatClient chatClient, LlmProperties llmProperties) {
        this.chatClient = chatClient;
        this.llmProperties = llmProperties;
    }

    @Override
    public ExtractionResult extract(ParsedDocument document) {
        return new ExtractionOrchestrator(chatClient, llmProperties).extract(document);
    }
}
