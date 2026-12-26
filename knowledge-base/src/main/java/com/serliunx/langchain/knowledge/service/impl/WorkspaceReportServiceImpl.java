package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.knowledge.dto.WorkspaceReport;
import com.serliunx.langchain.knowledge.mapper.WorkspaceReportMapper;
import com.serliunx.langchain.knowledge.service.WorkspaceReportService;
import com.serliunx.langchain.knowledge.service.KnowledgeBaseApiCode;
import com.serliunx.langchain.framework.common.web.*;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.*;

/**
 * 在一致快照中汇总当前账号的资源和检索指标。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class WorkspaceReportServiceImpl implements WorkspaceReportService {
    private final WorkspaceReportMapper mapper;

    /** 汇总全量工作区，不使用近期列表推算数量。 */
    @Override
    public WorkspaceReport overview(UUID owner) {
        var t=mapper.totals(owner);
        return new WorkspaceReport(t.libraries(),t.files(),t.bytes(),t.documents(),t.published(),t.active(),t.failed(),
                t.chunks(),mapper.recent(owner));
    }

    /** 汇总指定库的引用和切片，其他账号的知识库按不存在处理。 */
    @Override
    public WorkspaceReport.Library library(UUID owner, UUID id) {
        var summary = mapper.library(owner, id);
        if (summary == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, KnowledgeBaseApiCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
        }
        return summary;
    }

    /** 返回给定时间范围的趋势及当前资源分布。 */
    @Override
    public WorkspaceReport.Charts charts(UUID owner,int days) {
        if (days<1 || days>30) throw new ApiException(HttpStatus.BAD_REQUEST,CommonApiCode.INVALID_REQUEST,"统计区间为 1 至 30 天");
        return new WorkspaceReport.Charts(mapper.storage(owner),mapper.formats(owner),mapper.growth(owner,days),
                mapper.popular(owner,days),mapper.applications(owner,days),mapper.misses(owner,days),mapper.errors(owner));
    }

    /** 过滤账号拥有的文档并分页。 */
    @Override
    public PageResult<WorkspaceReport.Task> tasks(UUID owner,UUID library,String status,PageQuery page) {
        if (status!=null && !Set.of("PENDING","PROCESSING","READY","FAILED").contains(status)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,CommonApiCode.INVALID_REQUEST,"无效的任务状态");
        }
        var rows=mapper.tasks(new Page<>(page.page(),page.size()),owner,library,status);
        return new PageResult<>(rows.getRecords(),rows.getCurrent(),rows.getSize(),rows.getTotal());
    }
}
