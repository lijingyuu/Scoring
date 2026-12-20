package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.domain.vo.TournamentDisplayVO;
import com.scoring.backend.security.AuthGuard;
import com.scoring.backend.service.tournament.TournamentDisplayService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TournamentDisplayController {
    private final AuthGuard auth;
    private final TournamentDisplayService display;

    public TournamentDisplayController(AuthGuard auth, TournamentDisplayService display) {
        this.auth = auth;
        this.display = display;
    }

    @GetMapping("/api/v1/tournaments/{id}/divisions/{divisionId}/display")
    public ApiResponse<TournamentDisplayVO> get(@PathVariable String id, @PathVariable String divisionId,
                                                 HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return ApiResponse.ok(display.get(auth.requireUserId(), id, divisionId));
    }
}
