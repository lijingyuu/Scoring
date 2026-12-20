package com.scoring.backend.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.security.AuthGuard;
import com.scoring.backend.service.tournament.MatchCourtService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/tournaments")
public class MatchCourtController {
    private final AuthGuard auth;
    private final MatchCourtService courts;

    public MatchCourtController(AuthGuard auth, MatchCourtService courts) {
        this.auth = auth;
        this.courts = courts;
    }

    @PutMapping("/{id}/matches/{matchId}/court")
    public ApiResponse<Void> setCourt(@PathVariable String id, @PathVariable String matchId,
                                      @RequestBody JsonNode request) {
        String user = auth.requireUserId();
        JsonNode value = request.path("courtNo");
        if (!value.isNull() && (!value.isIntegralNumber() || !value.canConvertToInt()
                || value.intValue() < 1 || value.intValue() > 999)) {
            throw new IllegalArgumentException("场地号须为 1～999 的整数，清空请传 null");
        }
        courts.setCourt(user, id, matchId, value.isNull() ? null : value.intValue());
        return ApiResponse.ok();
    }
}
