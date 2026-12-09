package com.scoring.backend.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 团体赛父场胜方指定请求体：PUT /api/v1/matches/{parentMatchId}/team-match/decide
 */
public class DecideTeamMatchWinnerReq {

    @NotBlank(message = "winnerSide不能为空")
    @Pattern(regexp = "left|right", message = "获胜方参数不合法，只能为 left 或 right")
    private String winnerSide;

    @NotBlank(message = "判定原因不能为空")
    @Size(max = 200, message = "判定原因不能超过200字")
    private String reason;

    public String getWinnerSide() { return winnerSide; }
    public void setWinnerSide(String winnerSide) { this.winnerSide = winnerSide; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
