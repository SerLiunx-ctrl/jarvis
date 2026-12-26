package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.AccountAppearanceRequest;
import com.serliunx.langchain.knowledge.dto.AccountAppearanceResponse;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;

import java.util.UUID;

/**
 * 定义账号外观偏好的查询与保存操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
public interface AccountAppearanceService {

    /**
     * 获取当前账号已保存的外观偏好。
     *
     * @param accountId 当前认证账号的标识
     * @return 外观偏好，从未保存时四个字段均为空
     * @throws KnowledgeApiException 账号不存在时抛出
     */
    AccountAppearanceResponse find(UUID accountId);

    /**
     * 为当前账号同时保存主题模式、强调色、浅色主题和深色主题。
     *
     * @param accountId 当前认证账号的标识
     * @param request 本次提交的完整外观偏好
     * @return 本次保存的外观偏好
     * @throws KnowledgeApiException 偏好无效或账号不存在时抛出
     */
    AccountAppearanceResponse update(UUID accountId, AccountAppearanceRequest request);
}
