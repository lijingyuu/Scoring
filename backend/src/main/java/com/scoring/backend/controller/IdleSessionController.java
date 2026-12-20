package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.security.AuthGuard;
import com.scoring.backend.service.match.IdleSessionService;
import com.scoring.backend.service.match.IdleSessionService.Session;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class IdleSessionController {
    private final AuthGuard auth;
    private final IdleSessionService sessions;

    public IdleSessionController(AuthGuard auth, IdleSessionService sessions) {
        this.auth = auth;
        this.sessions = sessions;
    }

    public record Activity(Long sequence) {}
    public record Release(String version) {}

    @PostMapping("/matches/{id}/idle-lock")
    public ApiResponse<Session> acquire(@PathVariable("id") String id,
            @RequestHeader(value = "X-Match-Lock-Token", required = false) String resume) {
        return ApiResponse.ok(sessions.acquire(auth.requireUserId(), id, resume));
    }

    // 只读心跳不挤占同场馆多个裁判共用的写请求配额。
    @GetMapping("/matches/{id}/idle-lock/check")
    public ApiResponse<Long> remaining(@PathVariable("id") String id,
            @RequestHeader("X-Match-Lock-Token") String token, jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(sessions.check(auth.requireUserId(), id, token, null));
    }

    @PostMapping("/matches/{id}/idle-lock/check")
    public ApiResponse<Long> check(@PathVariable("id") String id,
            @RequestHeader("X-Match-Lock-Token") String token, @RequestBody Activity input) {
        return ApiResponse.ok(sessions.check(auth.requireUserId(), id, token, input.sequence()));
    }

    @PostMapping("/tournaments/{tournamentId}/matches/{id}/force-release")
    public ApiResponse<IdleSessionService.ReleaseResult> release(@PathVariable("tournamentId") String tournament,
            @PathVariable("id") String id, @RequestBody Release input) {
        return ApiResponse.ok(sessions.forceRelease(auth.requireUserId(), tournament, id, input.version()));
    }
}
