package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.ApplicationCall;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;

import java.util.UUID;

/**
 * 在应用认证后执行额度控制和调用记录查询。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface ApplicationCallService {

    /** 尝试占用当前应用的一次请求额度，超限时返回 false。 */
    boolean accept(ApplicationPrincipal principal);

    /** 记录一次已认证请求的操作、状态、知识库范围及耗时。 */
    void record(ApplicationPrincipal principal, String operation, int status, long elapsedMs);

    /** 在账号范围内按应用、知识库及页码返回请求记录。 */
    PageResult<ApplicationCall> calls(UUID owner, UUID appId, UUID knowledgeBaseId, PageQuery page);
}
