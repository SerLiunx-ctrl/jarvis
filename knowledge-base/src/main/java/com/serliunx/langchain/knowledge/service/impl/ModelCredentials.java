package com.serliunx.langchain.knowledge.service.impl;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

import static com.serliunx.langchain.knowledge.service.ModelApiCode.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * 使用由部署者管理的 AES-GCM 主密钥加密模型凭证，绑定模型标识及地址。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Component
class ModelCredentials {
    private final SecureRandom random = new SecureRandom();
    private final String key;

    ModelCredentials(@Value("${jarvis.models.master-key:${JARVIS_MODEL_MASTER_KEY:}}") String key) {
        this.key = key;
    }

    String seal(UUID id, String endpoint, String token) {
        if (token.length()>4096 || token.chars().anyMatch(c -> c<33 || c>126)) throw INVALID.error("模型密钥格式无效");
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        byte[] encrypted = process(Cipher.ENCRYPT_MODE,id,endpoint,nonce,token.getBytes(UTF_8));
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(nonce.length + encrypted.length)
                .put(nonce).put(encrypted).array());
    }

    String reveal(UUID id, String endpoint, String secret) {
        if (secret==null) return null;
        try {
            var bytes = ByteBuffer.wrap(Base64.getDecoder().decode(secret));
            byte[] nonce = new byte[12];
            bytes.get(nonce);
            byte[] ciphertext = new byte[bytes.remaining()];
            bytes.get(ciphertext);
            return new String(process(Cipher.DECRYPT_MODE,id,endpoint,nonce,ciphertext),UTF_8);
        } catch (IllegalArgumentException | java.nio.BufferUnderflowException error) {
            throw UNAVAILABLE.error("无法解密模型密钥，请联系管理员");
        }
    }

    private byte[] process(int mode, UUID id, String endpoint, byte[] nonce, byte[] payload) {
        try {
            byte[] raw = Base64.getDecoder().decode(key);
            if (raw.length!=32) throw new IllegalArgumentException();
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(raw,"AES"),new GCMParameterSpec(128,nonce));
            cipher.updateAAD((id+"|"+endpoint).getBytes(UTF_8));
            return cipher.doFinal(payload);
        } catch (IllegalArgumentException | GeneralSecurityException failure) {
            throw UNAVAILABLE.error("请正确配置 32 字节的 Base64 主密钥 JARVIS_MODEL_MASTER_KEY");
        }
    }
}
