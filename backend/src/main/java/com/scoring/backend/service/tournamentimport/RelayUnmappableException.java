package com.scoring.backend.service.tournamentimport;

/**
 * 羽毛球团体接力追分模板（teamMatchTemplate=2）为预置 UNMAPPABLE（《中间Schema v1.0》§6.2）：
 * 该模板下 RuleConfig 的 capPoint 被复用为"每队轮转人数"（钳制 3~12）、bestOf/gamesToWin 固定 1/1、
 * deuce=false——字段语义整体漂移，转换器直接中止并提示走人工建赛。
 */
public class RelayUnmappableException extends RuntimeException {

    public RelayUnmappableException() {
        super("接力追分赛（teamMatchTemplate=2）为预置 UNMAPPABLE 赛制：该模板下计分字段语义整体漂移，"
                + "无法由 AI 草稿确定性转换，请走人工建赛");
    }
}
