package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.KnowledgeGraphResponse;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Report;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchEvaluation.Run;

import java.util.UUID;

/**
 * 管理账号的检索评测集、对比运行和知识图谱查询。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface KnowledgeSearchLabService {

    /**
     * 分页读取评测集。
     *
     * @param owner 账号标识
     * @param page 分页设置
     * @return 当前页评测集
     */
    PageResult<KnowledgeSearchEvaluation> list(UUID owner, PageQuery page);

    /**
     * 保存评测集，校验所有预期目标归属。
     *
     * @param owner 账号标识
     * @param input 评测集
     * @return 保存结果
     */
    KnowledgeSearchEvaluation save(UUID owner, KnowledgeSearchEvaluation input);

    /**
     * 删除评测集及运行记录。
     *
     * @param owner 账号标识
     * @param id 评测集标识
     */
    void delete(UUID owner, UUID id);

    /**
     * 比较各个检索方案。
     *
     * @param owner 账号标识
     * @param run 对比请求
     * @return 各组统计和逐题命中
     */
    Report run(UUID owner, Run run);

    /** 后台评测每题开始与保存报告前校验租约及权限。 */
    Report runChecked(UUID owner, Run run, Runnable guard);

    /**
     * 按时间倒序读取运行报告。
     *
     * @param owner 账号标识
     * @param id 评测集标识
     * @param page 分页设置
     * @return 历史运行
     */
    PageResult<Report> history(UUID owner, UUID id, PageQuery page);

    /**
     * 在当前账号的单库内计算词条共现。
     *
     * @param owner 账号标识
     * @param id 知识库标识
     * @param term 可选的中心词
     * @return 关键词和关系证据
     */
    KnowledgeGraphResponse graph(UUID owner, UUID id, String term);
}
