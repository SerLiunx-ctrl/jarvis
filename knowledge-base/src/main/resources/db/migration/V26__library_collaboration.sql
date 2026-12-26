-- 协作身份只扩展协作入口，既有账号资源和应用查询保留原有的归属校验。
INSERT INTO sys_permission(code,name,group_name,description) VALUES
    ('collaboration:use','使用团队协作','知识库协作','管理组织和授权，访问获准的协作内容。'),
    ('collaboration:publish','发布知识库','知识库协作','将本人知识库发布到广场或签发只读分享链接。');
INSERT INTO sys_role_permission(role_id,permission)
SELECT r.id,p.code FROM sys_role r CROSS JOIN sys_permission p
WHERE p.code IN ('collaboration:use','collaboration:publish')
  AND r.code IN ('USER','DEVELOPER','ADVANCED','LEGACY','SUPER_ADMIN');

CREATE TABLE collaboration_team (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_account_id uuid NOT NULL REFERENCES account ON DELETE CASCADE,
    name varchar(80) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(owner_account_id,name)
);
CREATE TABLE collaboration_unit (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    team_id uuid NOT NULL REFERENCES collaboration_team ON DELETE CASCADE,
    kind text NOT NULL CHECK (kind IN ('DEPARTMENT','GROUP')),
    name varchar(80) NOT NULL,
    UNIQUE(team_id,kind,name), UNIQUE(team_id,id)
);
CREATE TABLE collaboration_member (
    team_id uuid REFERENCES collaboration_team ON DELETE CASCADE,
    account_id uuid REFERENCES account ON DELETE CASCADE,
    joined_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(team_id,account_id)
);
CREATE TABLE collaboration_membership (
    team_id uuid NOT NULL,
    unit_id uuid NOT NULL,
    account_id uuid NOT NULL,
    PRIMARY KEY(unit_id,account_id),
    FOREIGN KEY (team_id,unit_id) REFERENCES collaboration_unit(team_id,id) ON DELETE CASCADE,
    FOREIGN KEY (team_id,account_id) REFERENCES collaboration_member(team_id,account_id) ON DELETE CASCADE
);
CREATE INDEX collaboration_member_account ON collaboration_member(account_id);
CREATE INDEX collaboration_membership_account ON collaboration_membership(account_id);

-- 即使空白名单也必须维持限制。取消限制时级联清理文档的授权。
CREATE TABLE collaboration_restriction (
    document_id uuid PRIMARY KEY REFERENCES knowledge_document ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE collaboration_grant (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    knowledge_base_id uuid NOT NULL REFERENCES knowledge_base ON DELETE CASCADE,
    document_id uuid REFERENCES collaboration_restriction ON DELETE CASCADE,
    account_id uuid REFERENCES account ON DELETE CASCADE,
    team_id uuid REFERENCES collaboration_team ON DELETE CASCADE,
    unit_id uuid REFERENCES collaboration_unit ON DELETE CASCADE,
    access_level smallint NOT NULL CHECK (access_level BETWEEN 1 AND 3),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(account_id,team_id,unit_id)=1),
    CHECK (document_id IS NULL OR access_level<3)
);
CREATE UNIQUE INDEX collaboration_grant_subject ON collaboration_grant
    (knowledge_base_id,coalesce(document_id,knowledge_base_id),coalesce(account_id,team_id,unit_id));
CREATE INDEX collaboration_grant_doc ON collaboration_grant(document_id);
CREATE INDEX collaboration_grant_account ON collaboration_grant(account_id);
CREATE INDEX collaboration_grant_team ON collaboration_grant(team_id);
CREATE INDEX collaboration_grant_unit ON collaboration_grant(unit_id);
CREATE VIEW collaboration_effective_grant AS
WITH expanded AS (
    SELECT g.knowledge_base_id,g.document_id,g.account_id,g.access_level
    FROM collaboration_grant g WHERE g.account_id IS NOT NULL
    UNION ALL SELECT g.knowledge_base_id,g.document_id,m.account_id,g.access_level
    FROM collaboration_grant g JOIN collaboration_member m ON m.team_id=g.team_id
    UNION ALL SELECT g.knowledge_base_id,g.document_id,m.account_id,g.access_level
    FROM collaboration_grant g JOIN collaboration_membership m ON m.unit_id=g.unit_id
)
SELECT knowledge_base_id,document_id,account_id,max(access_level) AS access_level
FROM expanded GROUP BY knowledge_base_id,document_id,account_id;

CREATE VIEW collaboration_access AS
SELECT id AS knowledge_base_id,owner_account_id AS account_id,4 AS access_level FROM knowledge_base
UNION ALL
SELECT g.knowledge_base_id,g.account_id,g.access_level FROM collaboration_effective_grant g
JOIN knowledge_base b ON b.id=g.knowledge_base_id AND b.owner_account_id<>g.account_id
WHERE g.document_id IS NULL AND EXISTS(SELECT FROM sys_effective_permission p
    WHERE p.account_id=b.owner_account_id AND p.permission='collaboration:use');

CREATE VIEW collaboration_document AS
SELECT a.account_id,a.knowledge_base_id,d.id AS document_id,f.file_name,d.format,d.status,d.created_at,
       r.document_id IS NOT NULL AS restricted,
       CASE WHEN r.document_id IS NULL OR a.access_level=4 THEN a.access_level
            ELSE least(a.access_level,g.access_level) END AS access_level
FROM collaboration_access a
JOIN knowledge_effective_document d ON d.knowledge_base_id=a.knowledge_base_id
JOIN knowledge_file f ON f.id=d.file_id
LEFT JOIN collaboration_restriction r ON r.document_id=d.id
LEFT JOIN collaboration_effective_grant g ON g.document_id=d.id AND g.account_id=a.account_id AND g.knowledge_base_id=a.knowledge_base_id
WHERE r.document_id IS NULL OR a.access_level=4 OR g.access_level IS NOT NULL;

CREATE TABLE collaboration_publication (
    knowledge_base_id uuid PRIMARY KEY REFERENCES knowledge_base ON DELETE CASCADE,
    description varchar(500) NOT NULL DEFAULT '',
    visibility text NOT NULL DEFAULT 'PRIVATE' CHECK(visibility IN ('PRIVATE','LISTED','PUBLIC')),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE collaboration_follow (
    knowledge_base_id uuid REFERENCES knowledge_base ON DELETE CASCADE,
    account_id uuid REFERENCES account ON DELETE CASCADE,
    favorite boolean NOT NULL DEFAULT false,
    subscribed boolean NOT NULL DEFAULT false,
    last_seen timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(knowledge_base_id,account_id)
);
CREATE INDEX collaboration_follow_account ON collaboration_follow(account_id);
CREATE TABLE collaboration_request (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    knowledge_base_id uuid NOT NULL REFERENCES knowledge_base ON DELETE CASCADE,
    account_id uuid NOT NULL REFERENCES account ON DELETE CASCADE,
    requested_level smallint NOT NULL CHECK(requested_level IN (1,2)),
    note varchar(300) NOT NULL,
    status text NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','APPROVED','REJECTED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    reviewed_at timestamptz,
    reviewed_by uuid REFERENCES account
);
CREATE UNIQUE INDEX collaboration_pending ON collaboration_request(knowledge_base_id,account_id) WHERE status='PENDING';
CREATE INDEX collaboration_request_member ON collaboration_request(account_id,created_at DESC);

-- 发布方停用、失去发布资格或撤销发布后，相同链接与广场页面均不得继续返回内容。
CREATE VIEW collaboration_publishable AS
SELECT b.id AS knowledge_base_id,b.name,b.owner_account_id,coalesce(p.visibility,'PRIVATE') AS visibility,
       coalesce(p.description,'') AS description,greatest(p.updated_at,b.updated_at) AS updated_at
FROM knowledge_base b LEFT JOIN collaboration_publication p ON p.knowledge_base_id=b.id
WHERE EXISTS (SELECT FROM sys_effective_permission s
              WHERE s.account_id=b.owner_account_id AND s.permission='collaboration:publish')
  AND EXISTS (SELECT FROM sys_effective_permission s
              WHERE s.account_id=b.owner_account_id AND s.permission='collaboration:use');

CREATE VIEW collaboration_catalog AS
SELECT p.knowledge_base_id,p.name,p.owner_account_id,p.visibility,p.description,
       greatest(p.updated_at,CASE WHEN p.visibility='PUBLIC' THEN (
            SELECT max(d.indexed_at) FROM knowledge_effective_document d
            WHERE d.knowledge_base_id=p.knowledge_base_id
              AND NOT EXISTS(SELECT FROM collaboration_restriction r WHERE r.document_id=d.id)
       ) END) AS updated_at
FROM collaboration_publishable p WHERE p.visibility<>'PRIVATE';
CREATE VIEW collaboration_subscription_updates AS
SELECT f.account_id,p.knowledge_base_id,p.name,p.updated_at
FROM collaboration_follow f JOIN collaboration_catalog p USING(knowledge_base_id)
WHERE f.subscribed AND p.updated_at>f.last_seen;

CREATE TABLE collaboration_link (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    knowledge_base_id uuid NOT NULL REFERENCES knowledge_base ON DELETE CASCADE,
    token_hash varchar(64) NOT NULL UNIQUE,
    password_hash text,
    expires_at timestamptz NOT NULL,
    max_views integer NOT NULL CHECK(max_views>0),
    views integer NOT NULL DEFAULT 0 CHECK(views BETWEEN 0 AND max_views),
    failed_attempts integer NOT NULL DEFAULT 0,
    blocked_until timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX collaboration_link_library ON collaboration_link(knowledge_base_id,created_at DESC);
CREATE TABLE collaboration_ticket (
    token_hash varchar(64) PRIMARY KEY,
    link_id uuid NOT NULL REFERENCES collaboration_link ON DELETE CASCADE,
    expires_at timestamptz NOT NULL
);
CREATE INDEX collaboration_ticket_link ON collaboration_ticket(link_id);
CREATE INDEX collaboration_ticket_expiry ON collaboration_ticket(expires_at);
