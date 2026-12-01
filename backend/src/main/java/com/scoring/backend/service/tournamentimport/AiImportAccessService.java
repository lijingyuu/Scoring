package com.scoring.backend.service.tournamentimport;

import cn.hutool.core.util.StrUtil;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.security.ForbiddenException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * AI 一键建赛使用资格判定（账号维度，类会员制）。
 * <p>
 * 当前规则：{@code app_user.ai_import_enabled = 1} 即有资格；列默认 0，所以全员默认无资格。
 * 授予 / 取消规则（人工开通、会员、有效期、按次配额等）尚未确定，后续只改本类，调用方不变。
 * <p>
 * 设计约束：拒绝文案不能命中前端鉴权失效判定（/401|登录态已失效|请先登录|无效token/），
 * 否则 admin-web 会把 403 当作登录过期清 token 踢回登录页。
 */
@Service
public class AiImportAccessService {

    /** 无资格时的统一拒绝文案（前端直接展示给用户） */
    public static final String MESSAGE_NOT_ENABLED = "当前账号暂未开通 AI 一键建赛资格";

    private final UserMapper userMapper;

    public AiImportAccessService(UserMapper userMapper) {
        this.userMapper = userMapper;
    }

    /** 是否有资格：用户不存在、未登录、列为空或为 0 一律视为无资格（默认关闭）；V36 起到期时间已过也视为无资格 */
    public boolean isEnabled(String userId) {
        if (StrUtil.isBlank(userId)) {
            return false;
        }
        User user = userMapper.selectById(userId);
        if (user == null || !Boolean.TRUE.equals(user.getAiImportEnabled())) {
            return false;
        }
        return user.getAiImportExpiresAt() == null || user.getAiImportExpiresAt().isAfter(LocalDateTime.now());
    }

    /**
     * 要求有资格，否则 403。
     * 用于真正消耗 LLM 的入口（创建解析任务）；草稿的查看 / 保存 / 提交不在此限，
     * 以便资格被取消后用户仍能处理已产出的草稿，不丢数据。
     */
    public void requireEnabled(String userId) {
        if (!isEnabled(userId)) {
            throw new ForbiddenException(MESSAGE_NOT_ENABLED);
        }
    }
}
