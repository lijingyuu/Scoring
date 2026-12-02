package com.scoring.backend.service.impl;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.scoring.backend.config.AuthProperties;
import com.scoring.backend.config.WechatProperties;
import com.scoring.backend.domain.dto.PasswordLoginReq;
import com.scoring.backend.domain.dto.RegisterReq;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.domain.vo.AuthLoginVO;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.security.DevIdentity;
import com.scoring.backend.security.UnauthorizedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.core.env.StandardEnvironment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceImplTest {

    @Mock
    private UserMapper userMapper;

    private StandardEnvironment environment;
    private AuthProperties authProperties;
    private WechatProperties wechatProperties;
    private AuthServiceImpl service;

    @BeforeEach
    void setUp() {
        authProperties = new AuthProperties();
        authProperties.setJwtSecret("test-jwt-secret-for-unit-testing");
        authProperties.setJwtExpireSeconds(3600L);

        wechatProperties = new WechatProperties();
        wechatProperties.setAppId("");
        wechatProperties.setAppSecret("");

        environment = new StandardEnvironment();
        environment.setActiveProfiles("dev");

        service = new AuthServiceImpl(userMapper, authProperties, wechatProperties, environment);
    }

    // ==================== loginWithCode ====================

    @Test
    void constructor_blankJwtSecret_shouldThrow() {
        AuthProperties blankAuthProperties = new AuthProperties();
        assertThrows(IllegalStateException.class,
                () -> new AuthServiceImpl(userMapper, blankAuthProperties, wechatProperties, environment));
    }

    @Test
    void constructor_wellKnownDefaultJwtSecretNonDev_shouldThrow() {
        AuthProperties defaultSecretProperties = new AuthProperties();
        defaultSecretProperties.setJwtSecret("change-me-jwt-secret");
        StandardEnvironment nonDevEnvironment = new StandardEnvironment();

        assertThrows(IllegalStateException.class,
                () -> new AuthServiceImpl(userMapper, defaultSecretProperties, wechatProperties, nonDevEnvironment));
    }

    @Test
    void constructor_wellKnownDefaultJwtSecretDev_shouldBeAllowed() {
        AuthProperties defaultSecretProperties = new AuthProperties();
        defaultSecretProperties.setJwtSecret("change-me-jwt-secret");

        assertNotNull(new AuthServiceImpl(userMapper, defaultSecretProperties, wechatProperties, environment));
    }

    @Test
    void constructor_customJwtSecretNonDev_shouldBeAllowed() {
        AuthProperties customSecretProperties = new AuthProperties();
        customSecretProperties.setJwtSecret("test-jwt-secret-for-unit-testing");
        StandardEnvironment nonDevEnvironment = new StandardEnvironment();

        assertNotNull(new AuthServiceImpl(userMapper, customSecretProperties, wechatProperties, nonDevEnvironment));
    }

    @Test
    void loginWithCode_blankCode_shouldThrow() {
        assertThrows(IllegalArgumentException.class,
                () -> service.loginWithCode(""));
        assertThrows(IllegalArgumentException.class,
                () -> service.loginWithCode(null));
    }

    @Test
    void loginWithCode_missingWechatConfigNonDev_shouldThrow() {
        StandardEnvironment nonDevEnvironment = new StandardEnvironment();
        AuthServiceImpl nonDevService = new AuthServiceImpl(userMapper, authProperties, wechatProperties, nonDevEnvironment);

        assertThrows(IllegalStateException.class,
                () -> nonDevService.loginWithCode("test-code-nondev"));
    }

    @Test
    void loginWithCode_newUser_shouldCreateAndReturnToken() {
        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);

        AuthLoginVO result = service.loginWithCode("test-code-123");

        assertNotNull(result);
        assertNotNull(result.getToken());
        assertTrue(result.getProfileCompleted());

        // Dev 固定身份：不同 code 也落到同一 openid，且资料默认完成
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User inserted = captor.getValue();
        assertEquals(DevIdentity.OPENID, inserted.getOpenid());
        assertTrue(inserted.getProfileCompleted());
        assertEquals(DevIdentity.NICKNAME, inserted.getNickname());
    }

    @Test
    void loginWithCode_differentCodesInDev_shouldResolveSameOpenid() {
        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);

        service.loginWithCode("code-a");
        service.loginWithCode("code-b");

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper, times(2)).insert(captor.capture());
        assertEquals(DevIdentity.OPENID, captor.getAllValues().get(0).getOpenid());
        assertEquals(DevIdentity.OPENID, captor.getAllValues().get(1).getOpenid());
    }

    @Test
    void loginWithCode_existingUser_shouldReturnToken() {
        User existingUser = new User();
        existingUser.setId(IdUtil.simpleUUID());
        existingUser.setOpenid("mock_test-code-456");
        existingUser.setNickname("小明");
        existingUser.setProfileCompleted(true);

        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existingUser);

        AuthLoginVO result = service.loginWithCode("test-code-456");

        assertNotNull(result);
        assertNotNull(result.getToken());
        assertTrue(result.getProfileCompleted());
    }

    @Test
    void loginWithCode_uncompletedProfile_shouldReturnFalse() {
        User existingUser = new User();
        existingUser.setId(IdUtil.simpleUUID());
        existingUser.setOpenid("mock_test-code-789");
        existingUser.setNickname(null);
        existingUser.setProfileCompleted(false);

        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existingUser);

        AuthLoginVO result = service.loginWithCode("test-code-789");

        assertNotNull(result.getToken());
        assertFalse(result.getProfileCompleted());
    }

    @Test
    void register_newUser_shouldHashPasswordAndReturnToken() {
        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);

        RegisterReq req = new RegisterReq();
        req.setUsername("Admin_01");
        req.setPassword("secret123");
        req.setNickname("管理员");

        AuthLoginVO result = service.register(req);

        assertNotNull(result.getToken());
        assertTrue(result.getProfileCompleted());

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User inserted = captor.getValue();
        assertEquals("admin_01", inserted.getUsername());
        assertEquals("管理员", inserted.getNickname());
        assertTrue(inserted.getProfileCompleted());
        assertNotNull(inserted.getPasswordHash());
        assertTrue(cn.hutool.crypto.digest.BCrypt.checkpw("secret123", inserted.getPasswordHash()));
    }

    @Test
    void register_duplicateUsername_shouldThrow() {
        User existingUser = new User();
        existingUser.setId("user-duplicate");
        existingUser.setUsername("admin");
        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existingUser);

        RegisterReq req = new RegisterReq();
        req.setUsername("Admin");
        req.setPassword("secret123");
        req.setNickname("管理员");

        assertThrows(IllegalArgumentException.class, () -> service.register(req));
    }

    @Test
    void register_duplicateKeyRace_shouldBecomeBusinessRejection() {
        // 串行模拟竞态：预检读不到（另一请求尚未提交），insert 撞唯一键
        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);
        doThrow(duplicateKeyException()).when(userMapper).insert(any(User.class));

        RegisterReq req = new RegisterReq();
        req.setUsername("Admin");
        req.setPassword("secret123");
        req.setNickname("管理员");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> service.register(req));
        assertEquals("用户名已被占用", ex.getMessage());
    }

    @Test
    void loginWithCode_duplicateKeyRace_shouldFallBackToExistingUser() {
        // 串行模拟竞态：首次查不到 → insert 撞唯一键 → 回查命中已建号用户，仍返回正常登录态
        User racedUser = new User();
        racedUser.setId("raced-user");
        racedUser.setOpenid("mock_test-code-race");
        racedUser.setProfileCompleted(true);
        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null, racedUser);
        doThrow(duplicateKeyException()).when(userMapper).insert(any(User.class));

        AuthLoginVO result = service.loginWithCode("test-code-race");

        assertNotNull(result.getToken());
        assertTrue(result.getProfileCompleted());
    }

    private static DuplicateKeyException duplicateKeyException() {
        return new DuplicateKeyException("duplicate key", new java.sql.SQLException("dup", "23505", 23505));
    }

    @Test
    void register_disabled_shouldThrow() {
        authProperties.setRegistrationEnabled(false);

        RegisterReq req = new RegisterReq();
        req.setUsername("admin");
        req.setPassword("secret123");
        req.setNickname("管理员");

        assertThrows(IllegalArgumentException.class, () -> service.register(req));
    }

    @Test
    void loginWithPassword_validPassword_shouldReturnToken() {
        User existingUser = new User();
        existingUser.setId("user-password");
        existingUser.setUsername("admin");
        existingUser.setPasswordHash(cn.hutool.crypto.digest.BCrypt.hashpw("secret123", cn.hutool.crypto.digest.BCrypt.gensalt()));
        existingUser.setProfileCompleted(true);
        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existingUser);

        PasswordLoginReq req = new PasswordLoginReq();
        req.setUsername("Admin");
        req.setPassword("secret123");

         AuthLoginVO result = service.loginWithPassword(req, "1.2.3.4");

        assertNotNull(result.getToken());
        assertTrue(result.getProfileCompleted());
    }

    @Test
    void loginWithPassword_wrongPassword_shouldThrow() {
        User existingUser = new User();
        existingUser.setId("user-password");
        existingUser.setUsername("admin");
        existingUser.setPasswordHash(cn.hutool.crypto.digest.BCrypt.hashpw("secret123", cn.hutool.crypto.digest.BCrypt.gensalt()));
        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existingUser);

        PasswordLoginReq req = new PasswordLoginReq();
        req.setUsername("admin");
        req.setPassword("bad-password");

         assertThrows(IllegalArgumentException.class, () -> service.loginWithPassword(req, "1.2.3.4"));
    }

    @Test
    void loginWithPassword_fiveFailures_shouldLockAccountForWindow() {
        User existingUser = new User();
        existingUser.setId("user-lock");
        existingUser.setUsername("admin");
        existingUser.setPasswordHash(cn.hutool.crypto.digest.BCrypt.hashpw("secret123", cn.hutool.crypto.digest.BCrypt.gensalt()));
        existingUser.setProfileCompleted(true);
        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existingUser);

        for (int i = 0; i < 5; i++) {
            PasswordLoginReq wrong = new PasswordLoginReq();
            wrong.setUsername("admin");
            wrong.setPassword("bad-password");
             assertThrows(IllegalArgumentException.class, () -> service.loginWithPassword(wrong, "1.2.3.4"));
        }

        // 第 6 次即使密码正确也被锁定拦截
        PasswordLoginReq correct = new PasswordLoginReq();
        correct.setUsername("admin");
        correct.setPassword("secret123");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                 () -> service.loginWithPassword(correct, "1.2.3.4"));
        assertEquals("尝试次数过多，请15分钟后再试", ex.getMessage());
    }

    @Test
    void loginWithPassword_successfulLogin_shouldResetFailureCount() {
        User existingUser = new User();
        existingUser.setId("user-reset");
        existingUser.setUsername("admin");
        existingUser.setPasswordHash(cn.hutool.crypto.digest.BCrypt.hashpw("secret123", cn.hutool.crypto.digest.BCrypt.gensalt()));
        existingUser.setProfileCompleted(true);
        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existingUser);

        // 4 次失败 + 1 次成功，成功应清零；再来 4 次失败仍不应锁定
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 4; i++) {
                PasswordLoginReq wrong = new PasswordLoginReq();
                wrong.setUsername("admin");
                wrong.setPassword("bad-password");
                 assertThrows(IllegalArgumentException.class, () -> service.loginWithPassword(wrong, "1.2.3.4"));
            }
            PasswordLoginReq correct = new PasswordLoginReq();
            correct.setUsername("admin");
            correct.setPassword("secret123");
             assertNotNull(service.loginWithPassword(correct, "1.2.3.4").getToken());
        }
    }
 
     @Test
     void loginWithPassword_unknownUser_shouldRunDummyBcryptAndRecordFailure() {
         when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(null);
 
         PasswordLoginReq req = new PasswordLoginReq();
         req.setUsername("nobody");
         req.setPassword("whatever1");
 
         // 用户不存在分支：文案与密码错误完全一致（防报文枚举），且哑哈希路径不抛出异常之外的差异
         for (int i = 0; i < 5; i++) {
             IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                     () -> service.loginWithPassword(req, "9.9.9.9"));
             assertEquals("用户名或密码错误", ex.getMessage());
         }
         // 第 5 次失败已记满 username+IP 复合 key，第 6 次请求被锁定拦截
         IllegalArgumentException lockEx = assertThrows(IllegalArgumentException.class,
                 () -> service.loginWithPassword(req, "9.9.9.9"));
         assertEquals("尝试次数过多，请15分钟后再试", lockEx.getMessage());
     }
 
     @Test
     void loginWithPassword_lockIsPerIp_otherClientStillLogsIn() {
         User existingUser = new User();
         existingUser.setId("user-dos");
         existingUser.setUsername("admin");
         existingUser.setPasswordHash(cn.hutool.crypto.digest.BCrypt.hashpw("secret123", cn.hutool.crypto.digest.BCrypt.gensalt()));
         existingUser.setProfileCompleted(true);
         when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existingUser);
 
         // 攻击者 IP 5 次错误密码 → 只锁「admin@5.5.5.5」
         for (int i = 0; i < 5; i++) {
             PasswordLoginReq wrong = new PasswordLoginReq();
             wrong.setUsername("admin");
             wrong.setPassword("bad-password");
             assertThrows(IllegalArgumentException.class, () -> service.loginWithPassword(wrong, "5.5.5.5"));
         }
         // 攻击者再用正确密码也被拦（该 IP 对该账号已锁）
         PasswordLoginReq stolen = new PasswordLoginReq();
         stolen.setUsername("admin");
         stolen.setPassword("secret123");
         assertThrows(IllegalArgumentException.class, () -> service.loginWithPassword(stolen, "5.5.5.5"));
 
         // 合法用户从另一 IP 用正确密码正常登录（账号本身未被锁死——DoS 失效）
         PasswordLoginReq legit = new PasswordLoginReq();
         legit.setUsername("admin");
         legit.setPassword("secret123");
         assertNotNull(service.loginWithPassword(legit, "8.8.8.8").getToken());
     }

    // ==================== verifyToken ====================

    @Test
    void verifyToken_validToken_shouldReturnUserId() {
        // First login to get a token
        User existingUser = new User();
        existingUser.setId("test-user-id-001");
        existingUser.setOpenid("mock_test-code-token");
        existingUser.setProfileCompleted(true);

        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existingUser);

        AuthLoginVO loginResult = service.loginWithCode("test-code-token");
        String token = loginResult.getToken();

        // Then verify it
        String userId = service.verifyToken(token);
        assertEquals("test-user-id-001", userId);
    }

    @Test
    void verifyToken_invalidToken_shouldThrow() {
        assertThrows(UnauthorizedException.class,
                () -> service.verifyToken("invalid-token-string"));
        assertThrows(UnauthorizedException.class,
                () -> service.verifyToken(""));
        assertThrows(UnauthorizedException.class,
                () -> service.verifyToken(null));
    }

    @Test
    void verifyToken_tamperedToken_shouldThrow() {
        User existingUser = new User();
        existingUser.setId("test-user-id-002");
        existingUser.setOpenid("mock_test-code-tamper");
        existingUser.setProfileCompleted(true);

        when(userMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(existingUser);

        AuthLoginVO loginResult = service.loginWithCode("test-code-tamper");
        String token = loginResult.getToken();

        // Tamper with the token
        String tampered = token.substring(0, token.length() - 5) + "xxxxx";

        assertThrows(UnauthorizedException.class,
                () -> service.verifyToken(tampered));
    }
}
