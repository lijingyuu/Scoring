package com.scoring.backend.service.tournamentimport.job;

import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.UserMapper;

/**
 * 导入链路集成测试的账号夹具：V35 后上传入口按 {@code app_user.ai_import_enabled} 判资格，
 * 测试里登录态伪造的 {@code user-1} 必须真实存在于 app_user 且有资格，否则全部上传被 403 拦下。
 */
final class AiImportTestUsers {

    private AiImportTestUsers() {
    }

    /** 按 id 插入或覆盖一个资料完备的账号，AI 一键建赛资格由参数决定 */
    static User upsert(UserMapper userMapper, String id, boolean aiImportEnabled) {
        User user = new User();
        user.setId(id);
        user.setOpenid("openid-" + id);
        user.setNickname("测试-" + id);
        user.setProfileCompleted(true);
        user.setAiImportEnabled(aiImportEnabled);
        if (userMapper.selectById(id) == null) {
            userMapper.insert(user);
        } else {
            userMapper.updateById(user);
        }
        return user;
    }

    /** 有资格的默认账号（绝大多数用例走这里） */
    static User enabled(UserMapper userMapper, String id) {
        return upsert(userMapper, id, true);
    }
}
