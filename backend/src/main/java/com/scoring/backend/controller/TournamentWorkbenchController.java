package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.domain.vo.TournamentWorkbenchVO;
import com.scoring.backend.security.AuthGuard;
import com.scoring.backend.service.tournament.TournamentWorkbenchService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TournamentWorkbenchController {
    private final AuthGuard auth;
    private final TournamentWorkbenchService workbench;

    public TournamentWorkbenchController(AuthGuard auth, TournamentWorkbenchService workbench) {
        this.auth = auth;
        this.workbench = workbench;
    }

    @GetMapping("/api/v1/tournaments/mine/workbench")
    public ApiResponse<TournamentWorkbenchVO> mine(HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return ApiResponse.ok(workbench.load(auth.requireUserId()));
    }
}
