package com.serliunx.langchain.framework.security.jwt;

/**
 * 封装已签发的访问令牌、认证类型和有效期。
 *
 * @param accessToken 签发后的访问令牌
 * @param tokenType 使用令牌时的认证类型
 * @param expiresIn 自签发起的有效时长，单位为秒
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public record IssuedToken(String accessToken, String tokenType, long expiresIn) {

    /**
     * 生成可用于日志的令牌摘要，仅展示认证类型和有效期。
     *
     * @return 令牌摘要
     */
    @Override
    public String toString() {
        return "IssuedToken[tokenType=" + tokenType + ", expiresIn=" + expiresIn + "]";
    }
}
