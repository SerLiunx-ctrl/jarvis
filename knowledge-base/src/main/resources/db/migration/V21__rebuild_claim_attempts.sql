-- 尝试次数按当前文档计，完成一项后清零，避免超时文档永久占用整库任务。
ALTER TABLE knowledge_rebuild ADD COLUMN item_attempts INTEGER NOT NULL DEFAULT 0;
