package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.dto.KnowledgeInsights.*;
import com.serliunx.langchain.knowledge.dto.TableAnalysis.*;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import java.util.UUID;

/**
 * 定义知识库表格分析、图检索、健康诊断和去重操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface KnowledgeInsightService {
    /** 按名称分页查询账号当前知识库内的有效表格文件。 */
    PageResult<SheetSource> tables(UUID owner, UUID library, String name, PageQuery page);

    /** 在平台账号的知识库内查询或比较 Excel 数据。 */
    Result query(UUID owner, Request request);

    /** 检查应用双重授权，再在指定知识库内执行结构化查询。 */
    Result query(ApplicationPrincipal app, Request request);

    /** 检索与指定实体或问题关联的证据路径。 */
    Graph graph(UUID owner, UUID library, String question, int hops, PageQuery page);

    /** 返回文档健康指标、正文重复与潜在冲突证据。 */
    Health health(UUID owner, UUID library, String kind, PageQuery page);

    /** 重新验证选中的重复证据，解除一个重复文档引用。 */
    void deduplicate(UUID owner, Deduplicate input);
}
