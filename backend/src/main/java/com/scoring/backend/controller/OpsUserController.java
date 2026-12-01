package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.domain.vo.OpsAiImportVO;
import com.scoring.backend.domain.vo.OpsPageVO;
import com.scoring.backend.domain.vo.OpsUserDetailVO;
import com.scoring.backend.domain.vo.OpsUserListItemVO;
import com.scoring.backend.service.ops.OpsUserService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 运维后台用户端点（/api/v1/ops/users，契约 B-Users）。
 * 鉴权由 OpsAuthInterceptor 统一硬门禁（无 token / 停用 / tv 不一致一律 401），控制器不再自查；
 * 变更审计在 OpsUserService 业务事务内写成功记录，失败由拦截器 afterCompletion 兜底。
 */
@RestController
@RequestMapping("/api/v1/ops/users")
public class OpsUserController {

    private final OpsUserService userService;

    public OpsUserController(OpsUserService userService) {
        this.userService = userService;
    }

    @GetMapping
    public ApiResponse<OpsPageVO<OpsUserListItemVO>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "all") String aiImport,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(userService.listUsers(keyword, aiImport, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<OpsUserDetailVO> detail(@PathVariable String id) {
        return ApiResponse.ok(userService.detail(id));
    }

    /** body: { enabled: boolean, expiresAt?: "yyyy-MM-dd HH:mm:ss"|null, note?: string|null } */
    @PutMapping("/{id}/ai-import")
    public ApiResponse<OpsAiImportVO> setAiImport(@PathVariable String id,
                                                  @RequestBody(required = false) Map<String, Object> body) {
        if (!(body != null && body.get("enabled") instanceof Boolean enabled)) {
            throw new IllegalArgumentException("enabled 不能为空");
        }
        // 缺省 = 不改（行内开关只翻 enabled）；显式 null = 清空（详情页留空到期/备注时传 null）
        boolean expiresProvided = body.containsKey("expiresAt");
        boolean noteProvided = body.containsKey("note");
        return ApiResponse.ok(userService.setAiImport(id, enabled,
                expiresProvided, textField(body, "expiresAt"),
                noteProvided, textField(body, "note")));
    }

    /** body: { userIds: [..], enabled: boolean } → { updated: n } */
    @PostMapping("/ai-import/batch")
    public ApiResponse<Map<String, Object>> batchAiImport(
            @RequestBody(required = false) Map<String, Object> body) {
        if (!(body != null && body.get("userIds") instanceof List<?> rawIds)) {
            throw new IllegalArgumentException("userIds 不能为空");
        }
        if (!(body.get("enabled") instanceof Boolean enabled)) {
            throw new IllegalArgumentException("enabled 不能为空");
        }
        List<String> userIds = rawIds.stream().map(String::valueOf).toList();
        return ApiResponse.ok(userService.batchSetAiImport(userIds, enabled));
    }

    private static String textField(Map<String, Object> body, String key) {
        return body != null && body.get(key) instanceof String text && !text.isBlank() ? text : null;
    }
}
