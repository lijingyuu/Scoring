package com.scoring.backend.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 团体赛子项作废（双方退赛）请求体：PUT /api/v1/matches/{childMatchId}/void
 */
public class VoidTeamMatchItemReq {

    @NotBlank(message = "作废原因不能为空")
    @Size(max = 200, message = "作废原因不能超过200字")
    private String reason;

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
