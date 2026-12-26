-- 仅绑定元数据的应用不必额外获得检索、文档或管理能力。
ALTER TABLE knowledge_application_grant DROP CONSTRAINT knowledge_application_grant_permissions_check,
    ADD CONSTRAINT knowledge_application_grant_permissions_check CHECK (permissions BETWEEN 0 AND 31);

ALTER TABLE account ADD COLUMN enabled boolean NOT NULL DEFAULT true,
    ADD COLUMN policy_version bigint NOT NULL DEFAULT 1,
    ADD COLUMN last_login_at timestamptz;

CREATE TABLE sys_admin_state (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    initialized_at timestamptz
);
INSERT INTO sys_admin_state DEFAULT VALUES;

CREATE TABLE sys_permission (
    code text PRIMARY KEY, name text NOT NULL, group_name text NOT NULL, description text NOT NULL
);
INSERT INTO sys_permission VALUES
    ('kb:list', '查看知识库', '知识库', '允许账号在平台内查看知识库。'),
    ('kb:create', '新建知识库', '知识库', '允许账号在平台内新建知识库。'),
    ('kb:update', '修改知识库', '知识库', '允许账号在平台内修改知识库。'),
    ('kb:delete', '删除知识库', '知识库', '允许账号在平台内删除知识库。'),
    ('kb:search', '执行检索', '知识库', '允许账号在平台内执行检索。'),
    ('kb:rebuild', '重建索引', '知识库', '允许账号在平台内重建索引。'),
    ('kb:evaluate', '管理与运行评测', '知识库', '允许账号在平台内管理与运行评测。'),
    ('kb:graph', '查看知识图谱', '知识库', '允许账号在平台内查看知识图谱。'),
    ('kb:strategy', '管理检索策略', '知识库', '允许账号在平台内管理检索策略。'),
    ('document:read', '查看文档', '文档与切片', '允许账号在平台内查看文档。'),
    ('document:upload', '上传或引用文件', '文档与切片', '允许账号在平台内上传或引用文件。'),
    ('document:download', '下载原文件', '文档与切片', '允许账号在平台内下载原文件。'),
    ('document:delete', '删除文件或解除引用', '文档与切片', '允许账号在平台内删除文件或解除引用。'),
    ('document:update', '修改文档及版本', '文档与切片', '允许账号在平台内修改文档及版本。'),
    ('document:ocr', '使用文字识别', '文档与切片', '允许账号在平台内使用文字识别。'),
    ('chunk:read', '查看切片', '文档与切片', '允许账号在平台内查看切片。'),
    ('chunk:edit', '编辑切片', '文档与切片', '允许账号在平台内编辑切片。'),
    ('source:manage', '管理和同步数据源', '工作区', '允许账号在平台内管理和同步数据源。'),
    ('application:manage', '管理应用和凭证', '工作区', '允许账号在平台内管理应用和凭证。'),
    ('dashboard:view', '查看数据看板', '工作区', '允许账号在平台内查看数据看板。'),
    ('open:kb:list', '列出知识库', '开放接口 · 知识库', '允许账号的应用在已授权范围内列出知识库。'),
    ('open:kb:detail', '查询知识库详情', '开放接口 · 知识库', '允许账号的应用在已授权范围内查询知识库详情。'),
    ('open:kb:create', '创建知识库', '开放接口 · 知识库', '允许账号的应用在已授权范围内创建知识库。'),
    ('open:kb:update', '更新知识库', '开放接口 · 知识库', '允许账号的应用在已授权范围内更新知识库。'),
    ('open:kb:delete', '删除知识库', '开放接口 · 知识库', '允许账号的应用在已授权范围内删除知识库。'),
    ('open:document:list', '列出文档', '开放接口 · 文档', '允许账号的应用在已授权范围内列出文档。'),
    ('open:document:detail', '查看文档详情', '开放接口 · 文档', '允许账号的应用在已授权范围内查看文档详情。'),
    ('open:document:upload', '上传文档', '开放接口 · 文档', '允许账号的应用在已授权范围内上传文档。'),
    ('open:document:delete', '删除文档引用', '开放接口 · 文档', '允许账号的应用在已授权范围内删除文档引用。'),
    ('open:document:reindex', '重建文档索引', '开放接口 · 文档', '允许账号的应用在已授权范围内重建文档索引。'),
    ('open:chunk:list', '列出切片', '开放接口 · 文档', '允许账号的应用在已授权范围内列出切片。'),
    ('open:chunk:context', '查询切片上下文', '开放接口 · 文档', '允许账号的应用在已授权范围内查询切片上下文。'),
    ('open:search', '检索知识库', '开放接口 · 调用', '允许账号的应用在已授权范围内检索知识库。'),
    ('open:search:batch', '批量检索', '开放接口 · 调用', '允许账号的应用在已授权范围内批量检索。'),
    ('open:mcp', '使用 MCP', '开放接口 · 调用', '允许账号的应用在已授权范围内使用 MCP。'),
    ('open:webhook', '使用 Webhook', '开放接口 · 调用', '允许账号的应用在已授权范围内使用 Webhook。');

CREATE TABLE sys_role (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), code text UNIQUE, name varchar(64) UNIQUE NOT NULL,
    description varchar(500) NOT NULL DEFAULT ''
);
CREATE TABLE sys_role_permission (
    role_id uuid REFERENCES sys_role ON DELETE CASCADE, permission text REFERENCES sys_permission,
    PRIMARY KEY(role_id, permission)
);
CREATE TABLE sys_account_role (
    account_id uuid REFERENCES account ON DELETE CASCADE, role_id uuid REFERENCES sys_role,
    PRIMARY KEY(account_id, role_id)
);
CREATE INDEX sys_account_role_members ON sys_account_role(role_id);
CREATE TABLE sys_account_permission (
    account_id uuid REFERENCES account ON DELETE CASCADE, permission text REFERENCES sys_permission,
    allowed boolean NOT NULL, PRIMARY KEY(account_id, permission)
);
INSERT INTO sys_role(code,name,description) VALUES
    ('SUPER_ADMIN','超级管理员','管理账号、权限、配额和审计，不改变知识库归属。'),
    ('USER','普通用户','使用个人知识库及平台功能，开放接口需另行授权。'),
    ('ADVANCED','高级用户','使用平台功能、开放检索和只读接口。'),
    ('DEVELOPER','开发者','使用平台功能和全部已登记的开放接口。'),
    ('GUEST','访客','仅访问公共页面与个人账号。'),
    ('LEGACY','存量用户','保留升级前已注册账号的业务能力。');
INSERT INTO sys_role_permission
SELECT r.id, p.code FROM sys_role r CROSS JOIN sys_permission p
WHERE r.code IN ('SUPER_ADMIN','LEGACY','DEVELOPER')
   OR (r.code IN ('USER','ADVANCED') AND p.code NOT LIKE 'open:%')
   OR (r.code = 'ADVANCED' AND p.code IN ('open:kb:list','open:kb:detail','open:document:list',
              'open:document:detail','open:chunk:list','open:chunk:context','open:search','open:search:batch'));

CREATE TABLE sys_quota_template (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), code text UNIQUE, name varchar(64) UNIQUE NOT NULL,
    description varchar(500) NOT NULL DEFAULT ''
);
CREATE TABLE sys_quota_template_item (
    template_id uuid REFERENCES sys_quota_template ON DELETE CASCADE,
    quota_key text, limit_value bigint NOT NULL CHECK (limit_value >= -1), PRIMARY KEY(template_id,quota_key)
);
CREATE TABLE sys_account_quota (
    account_id uuid PRIMARY KEY REFERENCES account ON DELETE CASCADE,
    template_id uuid NOT NULL REFERENCES sys_quota_template,
    overrides jsonb NOT NULL DEFAULT '{}'::jsonb
);
CREATE INDEX sys_account_quota_members ON sys_account_quota(template_id);
INSERT INTO sys_quota_template(code,name,description) VALUES
    ('USER','标准额度','新账号默认额度'), ('ADVANCED','高级额度','适合大容量知识库'),
    ('DEVELOPER','开发者额度','适合批量检索和应用集成'), ('LEGACY','不限额度','仍受系统总并发和部署限制约束');
INSERT INTO sys_quota_template_item
SELECT t.id,v.key,CASE t.code WHEN 'USER' THEN v.normal WHEN 'ADVANCED' THEN v.advanced
    WHEN 'DEVELOPER' THEN v.developer ELSE -1 END
FROM sys_quota_template t CROSS JOIN (VALUES
    ('libraries', 5, 30, 50),
    ('storageBytes', 1073741824, 10737418240, 53687091200),
    ('fileBytes', 20971520, 104857600, 209715200),
    ('files', 500, 5000, 20000),
    ('chunks', 50000, 500000, 2000000),
    ('searchConcurrency', 2, 5, 10),
    ('indexConcurrency', 1, 3, 5),
    ('pendingTasks', 50, 500, 2000),
    ('dailySearches', 500, 5000, 50000),
    ('dailyOcrPages', 50, 500, 2000),
    ('applications', 2, 10, 30),
    ('openPerMinute', 30, 120, 600),
    ('openDaily', 1000, 10000, 100000),
    ('sources', 2, 10, 30)
) v(key,normal,advanced,developer);

CREATE FUNCTION sys_quota_limit(p_account uuid, p_key text) RETURNS bigint
LANGUAGE sql STABLE AS $$
    SELECT coalesce((SELECT coalesce((q.overrides ->> p_key)::bigint, i.limit_value)
        FROM sys_account_quota q JOIN sys_quota_template_item i
          ON i.template_id=q.template_id AND i.quota_key=p_key
        JOIN account a ON a.id=q.account_id AND a.enabled
        WHERE q.account_id=p_account),0)
$$;

CREATE TABLE sys_operation_log (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(), operator_id uuid,
    operator text NOT NULL, action text NOT NULL, target text NOT NULL,
    detail text NOT NULL, created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX sys_operation_log_created ON sys_operation_log(created_at DESC,id);
CREATE INDEX sys_operation_log_target ON sys_operation_log(target,created_at DESC);

-- 保留升级前的已有账号。新注册账号始终使用普通角色，部署时未指定管理员也不会自动提权。
INSERT INTO sys_account_role SELECT a.id,r.id FROM account a,sys_role r WHERE r.code='LEGACY';
INSERT INTO sys_account_quota(account_id,template_id)
    SELECT a.id,t.id FROM account a,sys_quota_template t WHERE t.code='LEGACY';
CREATE FUNCTION sys_assign_defaults() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO sys_account_role SELECT NEW.id,id FROM sys_role WHERE code='USER';
    INSERT INTO sys_account_quota(account_id,template_id) SELECT NEW.id,id FROM sys_quota_template WHERE code='USER';
    RETURN NEW;
END $$;
CREATE TRIGGER sys_new_account AFTER INSERT ON account FOR EACH ROW EXECUTE FUNCTION sys_assign_defaults();

CREATE VIEW sys_effective_permission AS
SELECT a.id account_id, p.code permission
FROM account a CROSS JOIN sys_permission p
WHERE a.enabled AND coalesce(
    (SELECT x.allowed FROM sys_account_permission x WHERE x.account_id=a.id AND x.permission=p.code),
    EXISTS(SELECT FROM sys_account_role ar JOIN sys_role_permission rp USING (role_id)
           WHERE ar.account_id=a.id AND rp.permission=p.code))
UNION ALL
SELECT a.id,'system:admin' FROM account a JOIN sys_account_role ar ON ar.account_id=a.id
JOIN sys_role r ON r.id=ar.role_id WHERE a.enabled AND r.code='SUPER_ADMIN';

-- 列表和详情共用同一权限快照，不读取密码哈希和凭证。
CREATE VIEW sys_account_detail AS
SELECT a.id AS "accountId", a.username, a.enabled, a.created_at AS "createdAt",
       a.last_login_at AS "lastLoginAt", a.policy_version AS "policyVersion",
       roles.admin, roles.ids AS "roleIds", roles.names AS roles,
       q.template_id AS "templateId", t.name AS "templateName",
       ARRAY(SELECT permission FROM sys_account_permission WHERE account_id=a.id AND allowed ORDER BY permission) AS allow,
       ARRAY(SELECT permission FROM sys_account_permission WHERE account_id=a.id AND NOT allowed ORDER BY permission) AS deny,
       ARRAY(SELECT permission FROM sys_effective_permission WHERE account_id=a.id ORDER BY permission) AS permissions,
       q.overrides,
       (SELECT jsonb_object_agg(quota_key,limit_value) FROM sys_quota_template_item WHERE template_id=t.id) || q.overrides AS limits
FROM account a JOIN sys_account_quota q ON q.account_id=a.id JOIN sys_quota_template t ON t.id=q.template_id
CROSS JOIN LATERAL (
    SELECT bool_or(r.code IS NOT DISTINCT FROM 'SUPER_ADMIN') admin, array_agg(r.id ORDER BY r.id) ids,
           array_agg(r.name ORDER BY r.id) names
    FROM sys_account_role ar JOIN sys_role r ON r.id=ar.role_id WHERE ar.account_id=a.id
) roles;

CREATE VIEW sys_role_detail AS
SELECT r.id,r.code,r.name,r.description,r.code IS NOT NULL AS system,
    ARRAY(SELECT permission FROM sys_role_permission WHERE role_id=r.id ORDER BY permission) AS permissions,
    (SELECT count(*) FROM sys_account_role WHERE role_id=r.id) AS members FROM sys_role r;
CREATE VIEW sys_template_detail AS
SELECT t.id,t.code,t.name,t.description,t.code IS NOT NULL AS system,
    (SELECT jsonb_object_agg(quota_key,limit_value) FROM sys_quota_template_item WHERE template_id=t.id) AS limits,
    (SELECT count(*) FROM sys_account_quota WHERE template_id=t.id) AS members FROM sys_quota_template t;
