package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.WorkspaceReport;
import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import java.util.UUID;

/**
 * 提供概览、数据看板与文档任务分页。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface WorkspaceReportService {
    /** 获取账号全量汇总和最近引用。 */
    WorkspaceReport overview(UUID owner);
    /** 获取账号所属单库的容量、文档与索引条数。 */
    WorkspaceReport.Library library(UUID owner, UUID id);
    /** 按天数读取检索及资源分布。 */
    WorkspaceReport.Charts charts(UUID owner, int days);
    /** 分页读取跨库索引任务。 */
    PageResult<WorkspaceReport.Task> tasks(UUID owner, UUID library, String status, PageQuery page);
}
