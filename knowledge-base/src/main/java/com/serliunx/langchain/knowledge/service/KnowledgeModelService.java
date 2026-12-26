package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.model.ModelClient.Endpoint;
import com.serliunx.langchain.knowledge.dto.ModelDirectory.*;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * 提供模型目录、智能索引和受控模型调用能力。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface KnowledgeModelService {
    /** 管理员分页查询模型、健康及费用信息。 */
    PageResult<Item> list(String kind, String name, PageQuery query);
    /** 读取可用模型，不返回连接和密钥。 */
    PageResult<Choice> choices(PageQuery query);
    /** 注册或更新模型，核对能力及连接配置。 */
    Item save(UUID actor, Input input, boolean create);
    /** 移除未使用的模型。 */
    void delete(UUID actor, UUID id);
    /** 从可信 Ollama 服务读取已安装的模型。 */
    List<String> discover(UUID actor, String endpoint);
    /** 发送探测请求验证可用性。 */
    Item probe(UUID actor, UUID id);
    /** 查阅模型调用明细。 */
    PageResult<Call> calls(UUID modelId, PageQuery query);
    /** 查询指定账号所属知识库的智能设置。 */
    Intelligence settings(UUID owner, UUID knowledgeBaseId);
    /** 用于已完成授权校验的后台任务。 */
    Intelligence settings(UUID knowledgeBaseId);
    /** 持久化智能选项并使旧命中缓存失效。 */
    Intelligence saveSettings(UUID owner, Intelligence settings);
    /** 调用已绑定的模型做检索改写与问题拆解。 */
    List<String> expand(UUID modelId, String question);
    /** 调用已配置的模型给候选段落打分。 */
    List<Double> rerank(UUID modelId, String question, List<String> documents);
    /** 对图片执行描述或文字识别。 */
    String image(UUID modelId, boolean ocr, byte[] picture);
    /** 用模型目录管理实际向量请求的连接、并发和计费，未登记时使用默认连接。 */
    List<float[]> embedding(String provider, String name, int dimensions, boolean query,
                            List<String> input, Function<Endpoint,List<float[]>> fn);
}
