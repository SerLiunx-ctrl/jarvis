package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.ApplicationCreateRequest;
import com.serliunx.langchain.knowledge.dto.ApplicationCredentialsResponse;
import com.serliunx.langchain.knowledge.dto.ApplicationPolicy;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.dto.ApplicationResponse;
import com.serliunx.langchain.knowledge.dto.ApplicationUpdateRequest;
import com.serliunx.langchain.knowledge.dto.PublicKnowledgeBaseResponse;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;

import java.util.UUID;

/**
 * 定义账号的应用管理、应用密钥认证和知识库授权查询。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
public interface ApplicationService {

    /**
     * 为当前账号创建应用及授权，并返回新签发的密钥。
     *
     * @param ownerAccountId 当前登录账号
     * @param request 应用名称及绑定的知识库
     * @return 应用资料和本次密钥
     * @throws KnowledgeApiException 参数无效或知识库不可绑定时抛出
     */
    ApplicationCredentialsResponse create(UUID ownerAccountId, ApplicationCreateRequest request);

    /**
     * 分页查询已登录账号名下的应用。
     *
     * @param ownerAccountId 当前登录账号
     * @param pagination 页码和每页条数
     * @return 当前页的应用资料及分页统计
     */
    PageResult<ApplicationResponse> list(UUID ownerAccountId, PageQuery pagination);

    /**
     * 查询已登录账号名下的应用详情。
     *
     * @param ownerAccountId 当前登录账号
     * @param appId 应用标识
     * @return 应用资料
     * @throws KnowledgeApiException 应用不可访问时抛出
     */
    ApplicationResponse find(UUID ownerAccountId, UUID appId);

    /**
     * 修改应用资料，可在同一事务内替换知识库授权。
     *
     * @param ownerAccountId 当前登录账号
     * @param request 应用标识及需要修改的字段
     * @return 更新后的应用资料
     * @throws KnowledgeApiException 参数无效、应用或知识库不可访问时抛出
     */
    ApplicationResponse update(UUID ownerAccountId, ApplicationUpdateRequest request);

    /**
     * 为指定应用签发新密钥并立即替换旧密钥。
     *
     * @param ownerAccountId 当前登录账号
     * @param appId 应用标识
     * @return 应用资料和本次签发的密钥
     * @throws KnowledgeApiException 应用不可访问时抛出
     */
    ApplicationCredentialsResponse rotateKey(UUID ownerAccountId, UUID appId);

    /**
     * 删除当前账号名下的应用并清除知识库授权。
     *
     * @param ownerAccountId 当前登录账号
     * @param appId 应用标识
     * @throws KnowledgeApiException 应用不可访问时抛出
     */
    void delete(UUID ownerAccountId, UUID appId);

    /**
     * 校验启用应用的标识和密钥。
     *
     * @param appId 应用标识
     * @param appKey 调用方持有的应用密钥
     * @param remoteAddress 当前连接的直接来源地址
     * @return 已认证应用及其所属账号
     * @throws KnowledgeApiException 凭据无效或应用停用时抛出
     */
    ApplicationPrincipal authenticate(UUID appId, String appKey, String remoteAddress);

    /**
     * 分页查询已认证应用可以访问的已启用知识库。
     *
     * @param principal 已认证的应用
     * @param pagination 页码和每页条数
     * @return 当前页获授权的知识库
     */
    PageResult<PublicKnowledgeBaseResponse> listAccessibleKnowledgeBases(ApplicationPrincipal principal,
                                                                     PageQuery pagination);

    /**
     * 确认目标知识库当前可由已认证应用访问。
     *
     * @param principal 已认证的应用
     * @param knowledgeBaseId 目标知识库标识
     * @param permission 要检查的具体权限，查询知识库元数据时传空
     * @throws KnowledgeApiException 知识库未授权、停用或不存在时抛出
     */
    void requireKnowledgeBase(ApplicationPrincipal principal, UUID knowledgeBaseId, ApplicationPolicy.Permission permission);

    /** 查询当前账号指定应用的逐库权限、额度和密钥有效期。 */
    ApplicationPolicy policy(UUID ownerAccountId, UUID appId);
}
