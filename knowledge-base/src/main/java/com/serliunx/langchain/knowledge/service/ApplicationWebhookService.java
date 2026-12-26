package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.ApplicationWebhook;

import java.util.UUID;

/**
 * 配置应用事件订阅并在索引切换时记录待投递事件。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface ApplicationWebhookService {

    /** 查询当前账号所属应用的订阅配置及投递统计，不返回密钥。 */
    ApplicationWebhook.Settings settings(UUID ownerAccountId, UUID appId);

    /** 替换当前账号所属应用的订阅，返回本次订阅专用的签名密钥。 */
    ApplicationWebhook.Created subscribe(UUID ownerAccountId, ApplicationWebhook.Request request);

    /** 停止当前账号所属应用的订阅并清除待投递事件。 */
    void unsubscribe(UUID ownerAccountId, UUID appId);

    /** 在整库新索引切换的同一事务内登记重建完成事件。 */
    void rebuilt(UUID knowledgeBaseId);
}
