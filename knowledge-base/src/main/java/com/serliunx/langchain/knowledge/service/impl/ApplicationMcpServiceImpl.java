package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchRequest;
import com.serliunx.langchain.knowledge.service.ApplicationMcpService;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.service.ApplicationService;
import com.serliunx.langchain.knowledge.service.KnowledgeOpenApiService;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

/**
 * 校验 MCP 工具参数，复用开放接口的授权、检索和文档服务。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
class ApplicationMcpServiceImpl implements ApplicationMcpService {

    private static final Map<String, String> TOOL_PERMISSIONS = Map.of(
            "list_knowledge_bases", "open:kb:list",
            "search_knowledge", "open:search",
            "list_documents", "open:document:list",
            "get_document", "open:document:detail",
            "get_chunk_context", "open:chunk:context");

    private final AccessPolicyService access;
    private final ApplicationService applications;
    private final KnowledgeOpenApiService knowledge;
    private final ObjectMapper json;
    private final JsonNode catalog;

    ApplicationMcpServiceImpl(ApplicationService applications, KnowledgeOpenApiService knowledge, ObjectMapper json,
                              AccessPolicyService access)
            throws IOException {
        this.access = access;
        this.applications = applications;
        this.knowledge = knowledge;
        this.json = json;
        try (var resource = new ClassPathResource("mcp/knowledge-tools.json").getInputStream()) {
            this.catalog = json.readTree(resource);
        }
    }

    /** 按账号开通的开放能力筛选工具目录，不修改共享的工具定义。 */
    @Override
    public JsonNode tools(ApplicationPrincipal application) {
        var permissions = access.permissions(application.ownerAccountId());
        var result = json.createObjectNode();
        var tools = result.putArray("tools");
        for (var tool : catalog.get("tools")) {
            var permission = TOOL_PERMISSIONS.get(tool.get("name").asString());
            if (permission != null && permissions.contains(permission)) {
                tools.add(tool);
            }
        }
        return result;
    }

    /** 只执行固定白名单内的工具，业务权限与 HTTP 端点一致。 */
    @Override
    public Object call(ApplicationPrincipal application, String name, JsonNode arguments) {
        for (var tool : catalog.get("tools")) {
            if (tool.get("name").asString().equals(name)) {
                application.invocation().setTool(name);
                access.require(application.ownerAccountId(), TOOL_PERMISSIONS.get(name));
                validate(arguments, tool.get("inputSchema"));
                return switch (name) {
                    case "list_knowledge_bases" -> applications.listAccessibleKnowledgeBases(application, page(arguments));
                    case "search_knowledge" -> knowledge.search(application,
                            json.treeToValue(arguments, KnowledgeSearchRequest.class));
                    case "list_documents" -> knowledge.listDocuments(application, id(arguments, "knowledgeBaseId"),
                            page(arguments));
                    case "get_document" -> knowledge.findDocument(application, id(arguments, "knowledgeBaseId"),
                            id(arguments, "documentId"));
                    case "get_chunk_context" -> knowledge.context(application, id(arguments, "knowledgeBaseId"),
                            id(arguments, "documentId"), id(arguments, "chunkId"), arguments.path("window").asInt(2));
                    default -> throw new IllegalArgumentException();
                };
            }
        }
        throw new IllegalArgumentException();
    }

    private static PageQuery page(JsonNode args) {
        return new PageQuery(args.path("page").asInt(1), args.path("size").asInt(20));
    }

    private static UUID id(JsonNode args, String name) {
        String value = args.get(name).asString();
        UUID id = UUID.fromString(value);
        if (!id.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException();
        }
        return id;
    }

    private static void validate(JsonNode args, JsonNode schema) {
        if (!args.isObject()) {
            throw new IllegalArgumentException();
        }
        for (var name : schema.get("required")) {
            if (!args.has(name.asString())) {
                throw new IllegalArgumentException();
            }
        }
        for (var name : args.propertyNames()) {
            var type = schema.get("properties").path(name).path("type");
            var value = args.get(name);
            boolean valid = type.isString() && switch (type.asString()) {
                case "integer" -> value.isIntegralNumber() && value.canConvertToInt();
                case "string" -> value.isString();
                case "array" -> value.isArray() && !value.isEmpty() && value.size() <= 100;
                default -> false;
            };
            if (!valid) {
                throw new IllegalArgumentException();
            }
        }
    }
}
