package com.serliunx.langchain.framework.security.jwt;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * 生成用于 HS256 签名的 32 字节随机密钥，并以配置所需的 Base64 格式输出。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public final class JwtSecretGenerator {

    private static final int SECRET_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private JwtSecretGenerator() {
    }

    /**
     * 使用安全随机数生成 32 字节的 HS256 签名密钥，并转换为 Base64 格式。
     *
     * @return 可直接写入 JWT 签名密钥配置的 Base64 字符串
     */
    public static String generate() {
        byte[] secret = new byte[SECRET_BYTES];
        RANDOM.nextBytes(secret);
        return Base64.getEncoder().encodeToString(secret);
    }

    static void main() {
        System.out.println(generate());
    }
}
