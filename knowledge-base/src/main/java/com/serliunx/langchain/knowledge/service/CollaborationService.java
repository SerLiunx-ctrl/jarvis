package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.Collaboration.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;
import com.serliunx.langchain.knowledge.dto.KnowledgeSearchMatch;
import java.util.List;
import org.springframework.web.multipart.MultipartFile;

/**
 * 定义知识库协作的授权及业务操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface CollaborationService {
    /** 查询本人拥有和获准协作的知识库。 */
    PageResult<Library> libraries(UUID actor, UUID knowledgeBaseId, String name, PageQuery query);

    /** 按协作权限查询有效文档。 */
    PageResult<Doc> documents(UUID actor, UUID knowledgeBaseId, String name, PageQuery query);

    /** 查询可读文档中的已发布正文。 */
    PageResult<Excerpt> chapters(UUID actor, UUID knowledgeBaseId, UUID documentId, PageQuery query);

    /** 在获准的文档范围执行混合检索。 */
    List<KnowledgeSearchMatch> search(UUID actor, Question input);

    /** 上传文档到协作库并计入所有者额度。 */
    UUID upload(UUID actor, UUID knowledgeBaseId, MultipartFile file);

    /** 重建可编辑文档的索引。 */
    void reindex(UUID actor, DocumentInput input);

    /** 移除文档引用并保留原件。 */
    void unlink(UUID actor, UUID knowledgeBaseId, UUID documentId);

    /** 查询库级协作者或文档白名单。 */
    PageResult<Grant> grants(UUID actor, UUID knowledgeBaseId, UUID documentId, PageQuery query);

    /** 添加协作者或调整角色。 */
    void grant(UUID actor, GrantInput input);

    /** 收回指定协作授权。 */
    void revoke(UUID actor, UUID grantId);

    /** 切换文档可见性。 */
    void restrict(UUID actor, Restriction input);

    /** 提交访问申请。 */
    void apply(UUID actor, Apply input);

    /** 查询本人提交或待审批的申请。 */
    PageResult<AccessRequest> requests(UUID actor, UUID knowledgeBaseId, PageQuery query);

    /** 审批协作申请。 */
    void review(UUID actor, Review input);
}
