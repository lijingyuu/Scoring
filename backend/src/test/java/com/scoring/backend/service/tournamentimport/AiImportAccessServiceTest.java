package com.scoring.backend.service.tournamentimport;

import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.security.ForbiddenException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AI 一键建赛资格判定（V35）：只有 app_user.ai_import_enabled=1 才有资格；
 * 用户不存在 / 未登录 / 列为 NULL 或 0 一律无资格——即「全员默认无资格」。
 * 纯 Mockito，不起 Spring 上下文。
 */
class AiImportAccessServiceTest {

    private UserMapper userMapper;
    private AiImportAccessService service;

    @BeforeEach
    void setUp() {
        userMapper = Mockito.mock(UserMapper.class);
        service = new AiImportAccessService(userMapper);
    }

    private static User user(Boolean enabled) {
        User user = new User();
        user.setId("u-1");
        user.setAiImportEnabled(enabled);
        return user;
    }

    @Test
    void enabledOnlyWhenFlagIsTrue() {
        when(userMapper.selectById("u-1")).thenReturn(user(true));
        assertTrue(service.isEnabled("u-1"));
        assertDoesNotThrow(() -> service.requireEnabled("u-1"));
    }

    @Test
    void flagFalseOrNullMeansNoAccess() {
        when(userMapper.selectById("u-1")).thenReturn(user(false), user(null));
        assertFalse(service.isEnabled("u-1"), "显式 0 无资格");
        assertFalse(service.isEnabled("u-1"), "列 NULL（V35 前老账号）同样无资格");
    }

    @Test
    void unknownUserMeansNoAccessWithoutLeaking() {
        when(userMapper.selectById("ghost")).thenReturn(null);
        ForbiddenException ex = assertThrows(ForbiddenException.class, () -> service.requireEnabled("ghost"));
        assertTrue(ex.getMessage().equals(AiImportAccessService.MESSAGE_NOT_ENABLED),
                "用户不存在也统一报未开通，不区分「账号不存在」以免被用来探测账号");
    }

    @Test
    void blankUserIdShortCircuitsBeforeHittingDb() {
        assertFalse(service.isEnabled(null));
        assertFalse(service.isEnabled("  "));
        assertThrows(ForbiddenException.class, () -> service.requireEnabled(""));
        verify(userMapper, never()).selectById(anyString());
    }

    /** 文案红线：不能命中 admin-web 的鉴权失效判定，否则 403 会被当成登录过期踢回登录页 */
    @Test
    void rejectionMessageDoesNotLookLikeAuthFailure() {
        assertFalse(AiImportAccessService.MESSAGE_NOT_ENABLED.matches(".*(?:401|登录态已失效|请先登录|无效token).*"));
    }
}
