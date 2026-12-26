-- 空值表示原文件位于本地，非空值表示上传时使用的对象存储桶。
ALTER TABLE knowledge_document ADD COLUMN storage_bucket TEXT;
