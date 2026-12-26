package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.security.session.IssuedSession;
import com.serliunx.langchain.framework.security.session.SessionStoreUnavailableException;
import com.serliunx.langchain.knowledge.dto.AccountResponse;

import java.util.UUID;

/**
 * 定义账号注册、登录、退出登录和查询当前账号的业务接口。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public interface AuthService {

    String USERNAME_PATTERN = "^[A-Za-z0-9_]{3,32}$";

    /**
     * 校验注册凭据并创建账号。
     *
     * @param username 待注册的用户名
     * @param password 待设置的原始密码
     * @return 新账号的标识、用户名和创建时间
     */
    AccountResponse register(String username, String password);

    /**
     * 校验账号凭据，为验证通过的账号创建会话并签发访问令牌。
     *
     * @param username 待验证的用户名
     * @param password 待验证的原始密码
     * @return 签发的访问令牌及其有效期
     * @throws SessionStoreUnavailableException 会话存储无法创建会话时抛出
     */
    IssuedSession login(String username, String password);

    /**
     * 撤销当前已认证的会话。
     *
     * @param accessToken 已通过认证的访问令牌
     * @throws SessionStoreUnavailableException 会话存储无法完成撤销时抛出
     */
    void logout(String accessToken);

    /**
     * 按账号标识查询账号的基本资料。
     *
     * @param accountId 待查询的账号标识
     * @return 账号的标识、用户名和创建时间
     */
    AccountResponse findAccount(UUID accountId);
}
