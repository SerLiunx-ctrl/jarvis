package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.framework.common.web.PageQuery;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.knowledge.dto.Processing.*;
import java.io.InputStream;
import java.util.*;

/**
 * 定义知识库解析策略、模板、原件校正和受限归档导入的业务操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface ProcessingService {
    /** 查询所属知识库的有效解析规则。 */
    Settings settings(UUID owner,UUID library);

    /** 按读取时版本保存规则，收紧敏感处理时隔离旧索引。 */
    Settings save(UUID owner,Settings settings);

    /** 根据名称分页获取账号模板。 */
    PageResult<Template> templates(UUID owner,String name,PageQuery page);

    /** 新建或更新个人模板，返回持久化内容。 */
    Template saveTemplate(UUID owner,Template template);

    /** 删除个人模板，已应用的规则保持不变。 */
    void removeTemplate(UUID owner,UUID templateId);

    /** 分页列出本库文件的检测结果和校正状态。 */
    PageResult<Report> reports(UUID owner,UUID library,String name,Boolean detected,PageQuery page);

    /** 从原件解析切分前正文和敏感项，仅由文件所有者查阅。 */
    Draft draft(UUID owner,UUID library,UUID document);

    /** 保存正文或移除校正，重新排队并按库规则进入审核流程。 */
    void correct(UUID owner,Draft input);

    /** 预检压缩包后，逐个为用户添加文件及其知识库引用。 */
    List<Imported> importZip(UUID owner,UUID library,InputStream zip);

    /** 校验账号归属与总大小后打包原件，调用方传输完成后须释放临时文件。 */
    java.nio.file.Path download(UUID owner,Download input) throws java.io.IOException;
}
