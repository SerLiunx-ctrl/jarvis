INSERT INTO sys_permission(code,name,group_name,description)
VALUES ('kb:storage','存储核查','知识库','核查自己的原件、定位并清理孤立对象。');
INSERT INTO sys_role_permission SELECT id,'kb:storage' FROM sys_role WHERE code IN ('USER','ADVANCED','SUPER_ADMIN','LEGACY','DEVELOPER');
