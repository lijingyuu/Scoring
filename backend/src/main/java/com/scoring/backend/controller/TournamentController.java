package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.domain.dto.CreateTournamentReq;
import com.scoring.backend.domain.dto.UpdateDrawSlotsReq;
import com.scoring.backend.domain.dto.UpdateGroupAssignmentsReq;
import com.scoring.backend.domain.dto.GenerateKnockoutReq;
import com.scoring.backend.domain.dto.UpdateQualificationOverridesReq;
import com.scoring.backend.domain.dto.TournamentRefereeAuthReq;
import com.scoring.backend.domain.dto.UpdateTournamentRankingConfigReq;
import com.scoring.backend.domain.dto.UpdateTournamentRefereePasswordReq;
import com.scoring.backend.domain.dto.UpdateTournamentTeamReq;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.vo.DivisionDetailVO;
import com.scoring.backend.domain.vo.DivisionSummaryVO;
import com.scoring.backend.domain.vo.GroupStandingsVO;
import com.scoring.backend.domain.vo.KnockoutPreviewVO;
import com.scoring.backend.domain.vo.TournamentDetailVO;
import com.scoring.backend.domain.vo.TournamentListVO;
import com.scoring.backend.domain.vo.TournamentBracketVO;
import com.scoring.backend.domain.vo.TournamentGroupsVO;
import com.scoring.backend.domain.vo.TournamentRefereeAccessVO;
import com.scoring.backend.domain.vo.TournamentRefereeVO;
import com.scoring.backend.domain.vo.TournamentRankingConfigVO;
import com.scoring.backend.domain.vo.TournamentTeamsVO;
import com.scoring.backend.domain.vo.TournamentLiveVO;
import com.scoring.backend.security.AuthContext;
import com.scoring.backend.security.AuthGuard;
import com.scoring.backend.service.TournamentService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import com.scoring.backend.service.tournament.TournamentDrawService;
import com.scoring.backend.service.tournament.TournamentLiveService;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/tournaments")
public class TournamentController {

    private final TournamentService tournamentService;
    private final TournamentDrawService tournamentDrawService;
    private final AuthGuard authGuard;
    private final TournamentLiveService liveService;

    public TournamentController(TournamentService tournamentService,
                                TournamentDrawService tournamentDrawService,
                                AuthGuard authGuard,
                                TournamentLiveService liveService) {
        this.tournamentService = tournamentService;
        this.tournamentDrawService = tournamentDrawService;
        this.authGuard = authGuard;
        this.liveService = liveService;
    }

    @GetMapping
    public ApiResponse<List<TournamentListVO>> listTournaments(@RequestParam(value = "keyword", required = false) String keyword) {
        return ApiResponse.ok(tournamentService.listTournaments(AuthContext.getUserId(), keyword));
    }

    @PostMapping
    public ApiResponse<Map<String, String>> createTournament(@Valid @RequestBody CreateTournamentReq req) {
        String tournamentId = tournamentService.createTournament(authGuard.requireUserId(), req);
        Map<String, String> data = new HashMap<>();
        data.put("tournamentId", tournamentId);
        return ApiResponse.ok(data);
    }

    @GetMapping("/{id}")
    public ApiResponse<TournamentDetailVO> getTournamentDetail(@PathVariable("id") String id) {
        return ApiResponse.ok(tournamentService.getTournamentDetail(id, AuthContext.getUserId()));
    }

    @PutMapping("/{id}/archive")
    public ApiResponse<Void> archiveTournament(@PathVariable("id") String id) {
        tournamentService.archiveTournament(authGuard.requireUserId(), id);
        return ApiResponse.ok();
    }

    @PutMapping("/{id}/unarchive")
    public ApiResponse<Void> unarchiveTournament(@PathVariable("id") String id) {
        tournamentService.unarchiveTournament(authGuard.requireUserId(), id);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/favorite")
    public ApiResponse<Void> favoriteTournament(@PathVariable("id") String id) {
        tournamentService.favoriteTournament(authGuard.requireUserId(), id);
        return ApiResponse.ok();
    }

    @DeleteMapping("/{id}/favorite")
    public ApiResponse<Void> unfavoriteTournament(@PathVariable("id") String id) {
        tournamentService.unfavoriteTournament(authGuard.requireUserId(), id);
        return ApiResponse.ok();
    }

    @GetMapping("/{id}/bracket")
    public ApiResponse<TournamentBracketVO> getBracket(@PathVariable("id") String id) {
        return ApiResponse.ok(tournamentService.getBracket(id, AuthContext.getUserId()));
    }

    @GetMapping("/{id}/groups")
    public ApiResponse<TournamentGroupsVO> getGroups(@PathVariable("id") String id) {
        return ApiResponse.ok(tournamentService.getGroups(id, AuthContext.getUserId()));
    }

    @GetMapping("/{id}/group-standings")
    public ApiResponse<GroupStandingsVO> getGroupStandings(@PathVariable("id") String id) {
        return ApiResponse.ok(tournamentService.getGroupStandings(id, AuthContext.getUserId()));
    }

    @GetMapping("/{id}/ranking-config")
    public ApiResponse<TournamentRankingConfigVO> getRankingConfig(@PathVariable("id") String id) {
        return ApiResponse.ok(tournamentService.getRankingConfig(id, AuthContext.getUserId()));
    }

    @PutMapping("/{id}/ranking-config")
    public ApiResponse<TournamentRankingConfigVO> updateRankingConfig(@PathVariable("id") String id,
                                                                      @Valid @RequestBody UpdateTournamentRankingConfigReq req) {
        return ApiResponse.ok(tournamentService.updateRankingConfig(authGuard.requireUserId(), id, req));
    }

    @PutMapping("/{id}/qualification-overrides")
    public ApiResponse<Void> updateQualificationOverrides(@PathVariable("id") String id,
                                                          @RequestBody UpdateQualificationOverridesReq req) {
        tournamentService.updateQualificationOverrides(authGuard.requireUserId(), id, req);
        return ApiResponse.ok();
    }

    @GetMapping("/{id}/teams")
    public ApiResponse<TournamentTeamsVO> getTeams(@PathVariable("id") String id) {
        return ApiResponse.ok(tournamentService.getTeams(id, AuthContext.getUserId()));
    }

    @PutMapping("/{id}/teams/{participantId}")
    public ApiResponse<Void> updateTeam(@PathVariable("id") String id,
                                        @PathVariable("participantId") String participantId,
                                        @RequestBody UpdateTournamentTeamReq req) {
        tournamentService.updateTeam(authGuard.requireUserId(), id, participantId, req);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/knockout-preview")
    public ApiResponse<KnockoutPreviewVO> previewKnockout(@PathVariable("id") String id,
            @RequestParam(value = "versioned", defaultValue = "false") boolean versioned) {
        KnockoutPreviewVO preview = tournamentService.previewKnockout(authGuard.requireUserId(), id);
        return ApiResponse.ok(preview.forClient(versioned));
    }

    @PostMapping("/{id}/generate-knockout")
    public ApiResponse<Void> generateKnockout(@PathVariable("id") String id,
                                              @RequestBody(required = false) GenerateKnockoutReq req) {
        tournamentService.generateKnockout(authGuard.requireUserId(), id, req);
        return ApiResponse.ok();
    }

    @GetMapping("/{id}/divisions")
    public ApiResponse<List<DivisionSummaryVO>> listDivisions(@PathVariable("id") String id) {
        return ApiResponse.ok(tournamentService.listDivisions(id, AuthContext.getUserId()));
    }

    @GetMapping("/{id}/divisions/{divisionId}")
    public ApiResponse<DivisionDetailVO> getDivisionDetail(@PathVariable("id") String id,
                                                            @PathVariable("divisionId") String divisionId) {
        return ApiResponse.ok(tournamentService.getDivisionDetail(id, divisionId, AuthContext.getUserId()));
    }

    @GetMapping("/{id}/divisions/{divisionId}/referee-sessions")
    public ApiResponse<List<TournamentLiveService.RefereeSession>> getRefereeSessions(@PathVariable("id") String id,
            @PathVariable("divisionId") String divisionId) {
        return ApiResponse.ok(liveService.refereeSessions(authGuard.requireUserId(), id, divisionId));
    }

    @GetMapping("/{id}/divisions/{divisionId}/live")
    public ApiResponse<TournamentLiveVO> getDivisionLive(@PathVariable("id") String id,
            @PathVariable("divisionId") String divisionId) {
        return ApiResponse.ok(liveService.get(authGuard.requireUserId(), id, divisionId));
    }

    @GetMapping("/{id}/divisions/{divisionId}/bracket")
    public ApiResponse<TournamentBracketVO> getDivisionBracket(@PathVariable("id") String id,
                                                                @PathVariable("divisionId") String divisionId) {
        return ApiResponse.ok(tournamentService.getDivisionBracket(id, divisionId, AuthContext.getUserId()));
    }

    @GetMapping("/{id}/divisions/{divisionId}/groups")
    public ApiResponse<TournamentGroupsVO> getDivisionGroups(@PathVariable("id") String id,
                                                              @PathVariable("divisionId") String divisionId) {
        return ApiResponse.ok(tournamentService.getDivisionGroups(id, divisionId, AuthContext.getUserId()));
    }

    @GetMapping("/{id}/divisions/{divisionId}/group-standings")
    public ApiResponse<GroupStandingsVO> getDivisionGroupStandings(@PathVariable("id") String id,
                                                                    @PathVariable("divisionId") String divisionId) {
        return ApiResponse.ok(tournamentService.getDivisionGroupStandings(id, divisionId, AuthContext.getUserId()));
    }

    @GetMapping("/{id}/divisions/{divisionId}/ranking-config")
    public ApiResponse<TournamentRankingConfigVO> getDivisionRankingConfig(@PathVariable("id") String id,
                                                                            @PathVariable("divisionId") String divisionId) {
        return ApiResponse.ok(tournamentService.getDivisionRankingConfig(id, divisionId, AuthContext.getUserId()));
    }

    @PutMapping("/{id}/divisions/{divisionId}/ranking-config")
    public ApiResponse<TournamentRankingConfigVO> updateDivisionRankingConfig(@PathVariable("id") String id,
                                                                               @PathVariable("divisionId") String divisionId,
                                                                               @Valid @RequestBody UpdateTournamentRankingConfigReq req) {
        return ApiResponse.ok(tournamentService.updateDivisionRankingConfig(authGuard.requireUserId(), id, divisionId, req));
    }

    @PutMapping("/{id}/divisions/{divisionId}/qualification-overrides")
    public ApiResponse<Void> updateDivisionQualificationOverrides(@PathVariable("id") String id,
                                                                   @PathVariable("divisionId") String divisionId,
                                                                   @RequestBody UpdateQualificationOverridesReq req) {
        tournamentService.updateDivisionQualificationOverrides(authGuard.requireUserId(), id, divisionId, req);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/divisions/{divisionId}/knockout-preview")
    public ApiResponse<KnockoutPreviewVO> previewDivisionKnockout(@PathVariable("id") String id,
                                                                   @PathVariable("divisionId") String divisionId,
            @RequestParam(value = "versioned", defaultValue = "false") boolean versioned) {
        KnockoutPreviewVO preview = tournamentService.previewDivisionKnockout(authGuard.requireUserId(), id, divisionId);
        return ApiResponse.ok(preview.forClient(versioned));
    }

    @PutMapping("/{id}/divisions/{divisionId}/draw-slots")
    public ApiResponse<Void> updateDivisionDrawSlots(@PathVariable("id") String id,
                                                     @PathVariable("divisionId") String divisionId,
                                                     @RequestBody UpdateDrawSlotsReq req) {
        tournamentDrawService.updateDrawSlots(authGuard.requireUserId(), id, divisionId, req);
        return ApiResponse.ok();
    }

    @PutMapping("/{id}/divisions/{divisionId}/group-assignments")
    public ApiResponse<Void> updateDivisionGroupAssignments(@PathVariable("id") String id,
                                                            @PathVariable("divisionId") String divisionId,
                                                            @RequestBody UpdateGroupAssignmentsReq req) {
        tournamentDrawService.updateGroupAssignments(authGuard.requireUserId(), id, divisionId, req);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/divisions/{divisionId}/generate-knockout")
    public ApiResponse<Void> generateDivisionKnockout(@PathVariable("id") String id,
                                                       @PathVariable("divisionId") String divisionId,
                                                       @RequestBody(required = false) GenerateKnockoutReq req) {
        tournamentService.generateDivisionKnockout(authGuard.requireUserId(), id, divisionId, req);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/referee-auth")
    public ApiResponse<TournamentRefereeAccessVO> authenticateReferee(@PathVariable("id") String id,
                                                                      @Valid @RequestBody TournamentRefereeAuthReq req) {
        return ApiResponse.ok(tournamentService.authenticateReferee(authGuard.requireUserId(), id, req));
    }

    @GetMapping("/{id}/referees")
    public ApiResponse<List<TournamentRefereeVO>> listReferees(@PathVariable("id") String id) {
        return ApiResponse.ok(tournamentService.listReferees(authGuard.requireUserId(), id));
    }

    @DeleteMapping("/{id}/referees/{userId}")
    public ApiResponse<Void> removeReferee(@PathVariable("id") String id,
                                           @PathVariable("userId") String userId) {
        tournamentService.removeReferee(authGuard.requireUserId(), id, userId);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/referee-password")
    public ApiResponse<Void> updateRefereePassword(@PathVariable("id") String id,
                                                   @Valid @RequestBody UpdateTournamentRefereePasswordReq req) {
        tournamentService.updateRefereePassword(authGuard.requireUserId(), id, req);
        return ApiResponse.ok();
    }

    @GetMapping("/mine/favorites")
    public ApiResponse<List<TournamentListVO>> listMyFavorites() {
        return ApiResponse.ok(tournamentService.listFavoriteTournaments(authGuard.requireUserId()));
    }

    @GetMapping("/mine/created")
    public ApiResponse<List<TournamentListVO>> listMyCreated() {
        return ApiResponse.ok(tournamentService.listCreatedTournaments(authGuard.requireUserId()));
    }

    @GetMapping("/mine/archived")
    public ApiResponse<List<TournamentListVO>> listMyArchived() {
        return ApiResponse.ok(tournamentService.listArchivedTournaments(authGuard.requireUserId()));
    }
}
