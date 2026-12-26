package com.serliunx.langchain.framework.security.session;

/**
 * 封装已签发的会话令牌、认证类型和有效期。
 *
 * @param accessToken 签发的不透明访问令牌
 * @param tokenType 令牌的认证类型
 * @param expiresIn 自签发起的有效时长，单位为秒
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public record IssuedSession(String accessToken, String tokenType, long expiresIn) {

    /**
     * 生成可用于日志的会话摘要，仅包含认证类型和有效期。
     *
     * @return 会话摘要
     */
    @Override
    public String toString() {
        return "IssuedSession[tokenType=" + tokenType + ", expiresIn=" + expiresIn + "]";
    }
}
