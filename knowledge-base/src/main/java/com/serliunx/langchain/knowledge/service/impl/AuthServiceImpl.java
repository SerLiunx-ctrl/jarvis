package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.framework.security.session.IssuedSession;
import com.serliunx.langchain.framework.security.session.SessionService;
import com.serliunx.langchain.framework.security.session.SessionStoreUnavailableException;
import com.serliunx.langchain.knowledge.dto.AccountResponse;
import com.serliunx.langchain.knowledge.entity.AccountEntity;
import com.serliunx.langchain.knowledge.mapper.AccountMapper;
import com.serliunx.langchain.knowledge.service.AuthApiCode;
import com.serliunx.langchain.knowledge.service.AuthService;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 实现账号注册、登录凭据校验、会话管理和当前账号查询。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Service
public class AuthServiceImpl implements AuthService {

    private static final Pattern USERNAME = Pattern.compile(AuthService.USERNAME_PATTERN);
    private static final int MIN_REGISTRATION_PASSWORD_LENGTH = 8;
    private static final int MAX_PASSWORD_BYTES = 72;

    private final AccountMapper accountMapper;
    private final PasswordEncoder passwordEncoder;
    private final SessionService sessionService;
    private final String dummyPasswordHash;

    /**
     * 创建账号认证服务，并初始化用于校验未知账号的备用密码哈希。
     *
     * @param accountMapper 账号数据访问组件
     * @param passwordEncoder 密码哈希和校验组件
     * @param sessionService 创建和撤销登录会话的组件
     */
    public AuthServiceImpl(AccountMapper accountMapper, PasswordEncoder passwordEncoder, SessionService sessionService) {
        this.accountMapper = accountMapper;
        this.passwordEncoder = passwordEncoder;
        this.sessionService = sessionService;
        this.dummyPasswordHash = passwordEncoder.encode("unused-dummy-password");
    }

    /**
     * 校验注册凭据并保存密码哈希，在同一事务中读取新账号资料。
     *
     * @param username 待注册的用户名
     * @param password 待设置的原始密码
     * @return 包含数据库生成的账号标识和创建时间的新账号资料
     * @throws KnowledgeApiException 注册参数无效、用户名已被使用或查询不到新账号时抛出
     * @throws IllegalStateException 数据库未回填新账号标识时抛出
     */
    @Override
    @Transactional
    public AccountResponse register(String username, String password) {
        if (!validUsername(username)) {
            throw new KnowledgeApiException(HttpStatus.BAD_REQUEST, AuthApiCode.INVALID_USERNAME,
                    "用户名须由 3 至 32 个英文字母、数字或下划线组成");
        }
        if (!fitsBcrypt(password) || password.codePointCount(0, password.length()) < MIN_REGISTRATION_PASSWORD_LENGTH) {
            throw new KnowledgeApiException(HttpStatus.BAD_REQUEST, AuthApiCode.INVALID_PASSWORD,
                    "密码须至少包含 8 个字符，且最多占用 72 个 UTF-8 字节");
        }

        AccountEntity account = new AccountEntity();
        account.setUsername(username);
        account.setPasswordHash(passwordEncoder.encode(password));
        try {
            accountMapper.insert(account);
        } catch (DuplicateKeyException exception) {
            throw new KnowledgeApiException(HttpStatus.CONFLICT, AuthApiCode.USERNAME_ALREADY_EXISTS, "用户名已被使用");
        }

        UUID accountId = account.getId();
        if (accountId == null) {
            throw new IllegalStateException("数据库未返回新账号标识");
        }
        return findAccount(accountId);
    }

    /**
     * 查询账号的密码哈希并校验密码，验证通过后创建登录会话。
     *
     * @param username 待验证的用户名
     * @param password 待验证的原始密码
     * @return 签发的访问令牌及其有效期
     * @throws KnowledgeApiException 凭据缺失或无效时抛出
     * @throws SessionStoreUnavailableException 会话存储无法创建会话时抛出
     */
    @Override
    @Transactional
    public IssuedSession login(String username, String password) {
        if (!validUsername(username) || !fitsBcrypt(password)) {
            throw invalidCredentials();
        }

        var account = Optional.ofNullable(accountMapper.selectOne(Wrappers.<AccountEntity>lambdaQuery()
                .select(AccountEntity::getId, AccountEntity::getPasswordHash)
                .eq(AccountEntity::getUsername, username)));
        String hash = account.map(AccountEntity::getPasswordHash).orElse(dummyPasswordHash);
        if (!passwordEncoder.matches(password, hash)) {
            throw invalidCredentials();
        }
        UUID accountId = account.orElseThrow(AuthServiceImpl::invalidCredentials).getId();
        // 条件更新持有账号行锁直至签发结束，避免与管理员停用、清退会话交错。
        if (accountMapper.update(Wrappers.<AccountEntity>lambdaUpdate()
                .eq(AccountEntity::getId, accountId)
                .eq(AccountEntity::getEnabled, true)
                .set(AccountEntity::getLastLoginAt, OffsetDateTime.now())) != 1) {
            throw new KnowledgeApiException(HttpStatus.FORBIDDEN, AuthApiCode.ACCOUNT_DISABLED, "账号已停用");
        }
        return sessionService.issue(accountId);
    }

    /**
     * 撤销当前访问令牌对应的登录会话。
     *
     * @param accessToken 当前已认证的访问令牌
     * @throws SessionStoreUnavailableException 会话存储无法完成撤销时抛出
     */
    @Override
    public void logout(String accessToken) {
        sessionService.revoke(accessToken);
    }

    /**
     * 按账号标识查询资料并映射为账号响应对象。
     *
     * @param accountId 待查询的账号标识
     * @return 账号的标识、用户名和创建时间
     * @throws KnowledgeApiException 账号不存在或已停用时抛出
     */
    @Override
    public AccountResponse findAccount(UUID accountId) {
        var account = Optional.ofNullable(accountMapper.selectById(accountId))
                .orElseThrow(() -> new KnowledgeApiException(HttpStatus.NOT_FOUND, AuthApiCode.ACCOUNT_NOT_FOUND,
                        "账号不存在"));
        if (!Boolean.TRUE.equals(account.getEnabled())) {
            throw new KnowledgeApiException(HttpStatus.FORBIDDEN, AuthApiCode.ACCOUNT_DISABLED, "账号已停用");
        }
        return toAccountResponse(account);
    }

    private static AccountResponse toAccountResponse(AccountEntity account) {
        return new AccountResponse(account.getId(), account.getUsername(), account.getCreatedAt());
    }

    private static KnowledgeApiException invalidCredentials() {
        return new KnowledgeApiException(HttpStatus.UNAUTHORIZED, AuthApiCode.INVALID_CREDENTIALS, "用户名或密码不正确");
    }

    private static boolean validUsername(String username) {
        return username != null && USERNAME.matcher(username).matches();
    }

    private static boolean fitsBcrypt(String password) {
        return password != null && !password.isEmpty() && password.length() <= MAX_PASSWORD_BYTES
                && UTF_8.newEncoder().canEncode(password) && password.getBytes(UTF_8).length <= MAX_PASSWORD_BYTES;
    }
}
