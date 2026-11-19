package com.scoring.backend.service.tournamentimport.job;

import com.scoring.backend.service.tournamentimport.extract.ExtractionResult;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;

/**
 * 抽取执行入口：把"解析产物 → 中间 Schema 草稿"的编排从导入任务服务中解耦，
 * 生产走 {@link DefaultExtractionRunner}（每次任务新建非线程安全的 ExtractionOrchestrator），
 * 测试可整体替换以保证密闭（不触达 LLM）。
 */
public interface ExtractionRunner {

    ExtractionResult extract(ParsedDocument document);
}
