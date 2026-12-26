package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.RetrievalTuning.*;

import java.util.UUID;

/**
 * 按账号维护知识库检索规则，管理质量回归基线。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface RetrievalTuningService {
    /** 分页查看当前知识库的术语和检索干预。 */
    PageResult<Rule> list(UUID owner, UUID library, Kind kind, String keyword, PageQuery page);
    /** 保存规则并使旧缓存失效。 */
    Rule save(UUID owner, Rule input);
    /** 删除规则并使旧缓存失效。 */
    void delete(UUID owner, UUID library, UUID id);
    /** 读取当前监测计划、基线和最近指标，未配置返回空值。 */
    Monitor monitor(UUID owner, UUID library);
    /** 设置自动评测，评测集变化时重新建立基线。 */
    void watch(UUID owner, Schedule request);
    /** 停止监测，已生成的历史报告保留。 */
    void unwatch(UUID owner, UUID library);
    /** 重新评测，或者将最近一次结果设为基线。 */
    void trigger(UUID owner, UUID library, boolean accept);
}
