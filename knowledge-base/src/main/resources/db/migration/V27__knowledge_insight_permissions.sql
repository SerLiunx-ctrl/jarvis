INSERT INTO sys_permission(code,name,group_name,description) VALUES
    ('kb:table','结构化表格查询','知识库','在有效文档范围内按表头查询、统计及对比 Excel 工作表。'),
    ('kb:health','知识健康分析','知识库','查看索引覆盖率、内容近重复与潜在冲突证据。'),
    ('open:table:query','查询表格','开放接口 · 调用','使用逐库检索及文档读取授权查询已发布 Excel 表格。');

INSERT INTO sys_role_permission(role_id,permission)
SELECT r.id,p.code FROM sys_role r CROSS JOIN sys_permission p
WHERE (r.code IN ('SUPER_ADMIN','USER','ADVANCED','DEVELOPER','LEGACY') AND p.code IN ('kb:table','kb:health'))
   OR (r.code IN ('SUPER_ADMIN','DEVELOPER') AND p.code='open:table:query');
