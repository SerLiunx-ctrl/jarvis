package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import tools.jackson.databind.JsonNode;

/**
 * 向模型客户端公开通过逐库权限检查的只读工具。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface ApplicationMcpService {

    /** 仅返回应用所属账号已开通的只读工具名称、说明和参数模式。 */
    JsonNode tools(ApplicationPrincipal application);

    /** 验证工具入参并在当前应用授权范围内执行只读操作。 */
    Object call(ApplicationPrincipal application, String name, JsonNode arguments);
}
