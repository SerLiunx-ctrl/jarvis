package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.Collaboration.*;
import com.serliunx.langchain.framework.common.web.PageResult;
import com.serliunx.langchain.framework.common.web.PageQuery;
import java.util.UUID;

/**
 * 定义知识发布与分享的授权及业务操作。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface LibrarySharingService {
    /** 设置知识库在广场的可见范围。 */
    void publish(UUID actor, Publication input);

    /** 查询知识广场与我的收藏订阅。 */
    PageResult<Card> catalog(UUID actor, String name, String filter, PageQuery query);

    /** 修改收藏订阅或标记已读。 */
    void follow(UUID actor, Follow input);

    /** 签发只读分享链接。 */
    Key issue(UUID actor, LinkInput input);

    /** 查询本人知识库的分享情况。 */
    PageResult<Link> links(UUID actor, UUID knowledgeBaseId, PageQuery query);

    /** 撤销链接及全部阅读凭据。 */
    void revokeLink(UUID actor, UUID linkId);

    /** 公开浏览广场知识库。 */
    PageResult<Card> explore(String name, PageQuery query);

    /** 阅读公开内容或通过分享密钥访问。 */
    ReadPage content(Read input);
}
