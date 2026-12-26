package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.SpreadsheetQuery;
import com.serliunx.langchain.knowledge.dto.SpreadsheetResult;
import com.serliunx.langchain.knowledge.dto.WordPreview;

import java.util.UUID;

/**
 * 定义登录账号的 Word 预览与 Excel 查询操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface OfficePreviewService {

    /**
     * 读取账号文件中的标题和正文。
     *
     * @param owner 当前账号标识
     * @param fileId 文件标识
     * @param version 指定原件版本，缺省读取当前版本
     * @return Word 内容块
     */
    WordPreview word(UUID owner, UUID fileId, Integer version);

    /**
     * 对当前文件版本进行筛选、求和和分页。
     *
     * @param owner 当前账号标识
     * @param query 工作表及查询参数
     * @param version 指定原件版本，缺省读取当前版本
     * @return 表格与统计结果
     */
    SpreadsheetResult spreadsheet(UUID owner, SpreadsheetQuery query, Integer version);
}
