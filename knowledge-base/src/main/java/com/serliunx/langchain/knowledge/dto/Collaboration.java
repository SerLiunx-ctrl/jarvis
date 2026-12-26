package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 定义组织、资源授权、公开发布和只读分享请求及响应。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class Collaboration {
    private Collaboration() {}

    @Schema(name = "CollaborationTeam", description = "组织")
    public record Team(
            @Schema(description = "标识") UUID id,
            @Schema(description = "组织名称") String name,
            @Schema(description = "创建人") String owner,
            @Schema(description = "是否可管理") boolean managed,
            @Schema(description = "成员数") long members,
            @Schema(description = "创建时间") OffsetDateTime createdAt) {}

    @Schema(name = "CollaborationTeamInput", description = "新建或编辑组织")
    public record TeamInput(
            @Schema(description = "修改时必填") UUID teamId,
            @Schema(description = "组织名称") String name) {}

    @Schema(name = "CollaborationUnit", description = "部门或用户组")
    public record Unit(
            @Schema(description = "标识") UUID id,
            @Schema(description = "组织标识") UUID teamId,
            @Schema(description = "DEPARTMENT部门或GROUP用户组") String kind,
            @Schema(description = "名称") String name,
            @Schema(description = "成员数") long members) {}

    @Schema(name = "CollaborationUnitInput", description = "新建或编辑部门或用户组")
    public record UnitInput(
            @Schema(description = "组织标识") UUID teamId,
            @Schema(description = "修改时必填") UUID unitId,
            @Schema(description = "DEPARTMENT或GROUP") String kind,
            @Schema(description = "名称") String name) {}

    @Schema(name = "CollaborationMember", description = "组织成员")
    public record Member(
            @Schema(description = "账号标识") UUID accountId,
            @Schema(description = "用户名") String username,
            @Schema(description = "部门名称") String department,
            @Schema(description = "用户组名称") String groups,
            @Schema(description = "加入时间") OffsetDateTime joinedAt) {}

    @Schema(name = "CollaborationJoin", description = "加入组织或分组")
    public record Join(
            @Schema(description = "组织标识") UUID teamId,
            @Schema(description = "省略时加入组织并保留部门和用户组") UUID unitId,
            @Schema(description = "完整用户名") String username) {}

    @Schema(name = "CollaborationLibrary", description = "协作知识库")
    public record Library(
            @Schema(description = "知识库标识") UUID knowledgeBaseId,
            @Schema(description = "名称") String name,
            @Schema(description = "4所有者、3管理员、2编辑、1只读") int accessLevel,
            @Schema(description = "PRIVATE私有、LISTED仅目录、PUBLIC公开") String visibility,
            @Schema(description = "公开说明") String description,
            @Schema(description = "最近更新") OffsetDateTime updatedAt) {}

    @Schema(name = "CollaborationDoc", description = "可见协作文档")
    public record Doc(
            @Schema(description = "文档标识") UUID documentId,
            @Schema(description = "文件名") String fileName,
            @Schema(description = "格式") String format,
            @Schema(description = "索引状态") String status,
            @Schema(description = "生效角色级别") int accessLevel,
            @Schema(description = "是否限制协作可见范围") boolean restricted) {}

    @Schema(name = "CollaborationGrant", description = "协作授权")
    public record Grant(
            @Schema(description = "授权标识") UUID id,
            @Schema(description = "目标类型") String kind,
            @Schema(description = "账号或组织与分组名称") String label,
            @Schema(description = "3管理员、2编辑、1只读") int accessLevel) {}

    @Schema(name = "CollaborationGrantInput", description = "保存协作授权")
    public record GrantInput(
            @Schema(description = "知识库标识") UUID knowledgeBaseId,
            @Schema(description = "文档标识，省略为全库") UUID documentId,
            @Schema(description = "完整用户名，账号、组织或分组三选一") String username,
            @Schema(description = "组织标识") UUID teamId,
            @Schema(description = "部门或用户组标识") UUID unitId,
            @Schema(description = "1只读、2编辑、3管理员，文档最高为编辑") Integer accessLevel) {}

    @Schema(name = "CollaborationRestriction", description = "文档可见性")
    public record Restriction(
            @Schema(description = "知识库标识") UUID knowledgeBaseId,
            @Schema(description = "文档标识") UUID documentId,
            @Schema(description = "限定为所有者和获准的协作者，取消将清空白名单") Boolean restricted) {}

    @Schema(name = "CollaborationDocumentInput", description = "协作文档操作")
    public record DocumentInput(
            @Schema(description = "知识库标识") UUID knowledgeBaseId,
            @Schema(description = "文档标识") UUID documentId) {}

    @Schema(name = "CollaborationQuestion", description = "协作检索")
    public record Question(
            @Schema(description = "知识库标识") UUID knowledgeBaseId,
            @Schema(description = "问题") String question,
            @Schema(description = "返回1至20个结果") Integer topK) {}

    @Schema(name = "CollaborationExcerpt", description = "只读切片")
    public record Excerpt(
            @Schema(description = "文档名称") String fileName,
            @Schema(description = "切片序号") int chunkIndex,
            @Schema(description = "标题路径") String headingPath,
            @Schema(description = "正文") String content,
            @Schema(description = "页码") Integer pageNumber,
            @Schema(description = "工作表") String sheetName,
            @Schema(description = "单元格") String cellRange) {}

    @Schema(name = "CollaborationPublication", description = "广场发布")
    public record Publication(
            @Schema(description = "本人知识库标识") UUID knowledgeBaseId,
            @Schema(description = "PRIVATE隐藏、LISTED可申请、PUBLIC公开正文") String visibility,
            @Schema(description = "最多500字的对外说明") String description) {}

    @Schema(name = "CollaborationCard", description = "广场知识库")
    public record Card(
            @Schema(description = "知识库标识") UUID knowledgeBaseId,
            @Schema(description = "名称") String name,
            @Schema(description = "公开简介") String description,
            @Schema(description = "LISTED仅申请或PUBLIC可阅读") String visibility,
            @Schema(description = "最近更新") OffsetDateTime updatedAt,
            @Schema(description = "已收藏") boolean favorite,
            @Schema(description = "已订阅") boolean subscribed,
            @Schema(description = "订阅有更新") boolean unread,
            @Schema(description = "本人的最近申请状态") String requestStatus,
            @Schema(description = "本人协作级别") int accessLevel) {}

    @Schema(name = "CollaborationFollow", description = "收藏与订阅")
    public record Follow(
            @Schema(description = "知识库标识") UUID knowledgeBaseId,
            @Schema(description = "是否收藏") Boolean favorite,
            @Schema(description = "是否订阅") Boolean subscribed,
            @Schema(description = "确认已读更新") Boolean markRead) {}

    @Schema(name = "CollaborationAccessRequest", description = "申请记录")
    public record AccessRequest(
            @Schema(description = "申请标识") UUID id,
            @Schema(description = "申请用户") String username,
            @Schema(description = "知识库名称") String name,
            @Schema(description = "申请级别") int requestedLevel,
            @Schema(description = "申请理由") String note,
            @Schema(description = "处理状态") String status,
            @Schema(description = "申请时间") OffsetDateTime createdAt,
            @Schema(description = "审批时间") OffsetDateTime reviewedAt) {}

    @Schema(name = "CollaborationApply", description = "协作申请")
    public record Apply(
            @Schema(description = "广场知识库标识") UUID knowledgeBaseId,
            @Schema(description = "1只读、2编辑") Integer requestedLevel,
            @Schema(description = "申请理由") String note) {}

    @Schema(name = "CollaborationReview", description = "协作审批")
    public record Review(
            @Schema(description = "申请标识") UUID requestId,
            @Schema(description = "同意时立即授予对应角色") Boolean approve) {}

    @Schema(name = "CollaborationLink", description = "分享链接状态")
    public record Link(
            @Schema(description = "链接标识") UUID id,
            @Schema(description = "是否需要口令") boolean protectedByPassword,
            @Schema(description = "失效时间") OffsetDateTime expiresAt,
            @Schema(description = "总访问限制") int maxViews,
            @Schema(description = "已成功开启的会话数") int views,
            @Schema(description = "签发时间") OffsetDateTime createdAt) {}

    @Schema(name = "CollaborationLinkInput", description = "创建只读分享")
    public record LinkInput(
            @Schema(description = "本人知识库标识") UUID knowledgeBaseId,
            @Schema(description = "可选口令，至少6字符，最多72字节") String password,
            @Schema(description = "失效时间，最晚一年内") OffsetDateTime expiresAt,
            @Schema(description = "最多访问次数，1到100000") Integer maxViews) {}

    @Schema(name = "CollaborationKey", description = "只返回一次的分享密钥")
    public record Key(
            @Schema(description = "链接标识") UUID linkId,
            @Schema(description = "链接密钥") String key) {}

    @Schema(name = "CollaborationRead", description = "公开阅读")
    public record Read(
            @Schema(description = "公开库标识，与密钥和阅读凭据三选一") UUID knowledgeBaseId,
            @Schema(description = "分享密钥，首次打开扣除一次访问") String key,
            @Schema(description = "可选分享口令") String password,
            @Schema(description = "短期阅读凭据，后续翻页时使用") String ticket,
            @Schema(description = "可选文件名或正文关键字") String name,
            @Schema(description = "页码从1开始") Integer page,
            @Schema(description = "每页1至100条") Integer size) {}

    @Schema(name = "CollaborationReadPage", description = "可公开的有效切片")
    public record ReadPage(
            @Schema(description = "知识库名称") String name,
            @Schema(description = "分享阅读凭据，只在首次打开时返回") String ticket,
            @Schema(description = "阅读凭据过期时间") OffsetDateTime expiresAt,
            @Schema(description = "切片列表") List<Excerpt> records,
            @Schema(description = "当前页") int page,
            @Schema(description = "每页条数") int size,
            @Schema(description = "匹配总数") long total) {}
}
