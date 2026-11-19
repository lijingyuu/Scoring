package com.scoring.backend.service.tournamentimport;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 校验结果：blocking = 提交按钮不可点；warning = 可提交但计数展示；confidenceDowngrades = 锚定未命中、
 * 需强制降 low 的字段（实施方案 §5 分级口径）。
 */
public class ValidationResult {

    private final List<Issue> blockings = new ArrayList<>();

    private final List<Issue> warnings = new ArrayList<>();

    private final List<ConfidenceDowngrade> confidenceDowngrades = new ArrayList<>();

    public void addBlocking(String path, String rule, String message) {
        blockings.add(new Issue(path, rule, message));
    }

    public void addWarning(String path, String rule, String message) {
        warnings.add(new Issue(path, rule, message));
    }

    public void addConfidenceDowngrade(String path, String reason) {
        confidenceDowngrades.add(new ConfidenceDowngrade(path, reason));
    }

    /** 是否可提交（无阻断项） */
    public boolean isSubmittable() {
        return blockings.isEmpty();
    }

    public boolean hasBlockingRule(String rule) {
        return blockings.stream().anyMatch(i -> i.getRule().equals(rule));
    }

    public boolean hasWarningRule(String rule) {
        return warnings.stream().anyMatch(i -> i.getRule().equals(rule));
    }

    public List<Issue> getBlockings() {
        return Collections.unmodifiableList(blockings);
    }

    public List<Issue> getWarnings() {
        return Collections.unmodifiableList(warnings);
    }

    public List<ConfidenceDowngrade> getConfidenceDowngrades() {
        return Collections.unmodifiableList(confidenceDowngrades);
    }

    @Override
    public String toString() {
        return "ValidationResult{blockings=" + blockings.size()
                + ", warnings=" + warnings.size()
                + ", confidenceDowngrades=" + confidenceDowngrades.size() + "}";
    }

    /** 单条校验意见：字段路径 + 规则标识 + 中文说明 */
    public static class Issue {

        private final String path;

        private final String rule;

        private final String message;

        public Issue(String path, String rule, String message) {
            this.path = path;
            this.rule = rule;
            this.message = message;
        }

        public String getPath() { return path; }
        public String getRule() { return rule; }
        public String getMessage() { return message; }

        @Override
        public String toString() {
            return "[" + rule + "] " + path + ": " + message;
        }
    }

    /** 置信度降级记录：字段路径 + 降级原因 */
    public static class ConfidenceDowngrade {

        private final String path;

        private final String reason;

        public ConfidenceDowngrade(String path, String reason) {
            this.path = path;
            this.reason = reason;
        }

        public String getPath() { return path; }
        public String getReason() { return reason; }

        @Override
        public String toString() {
            return path + " (" + reason + ")";
        }
    }
}
