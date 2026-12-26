package com.serliunx.langchain.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.serliunx.langchain.knowledge.entity.KnowledgeSourceEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.UUID;

/**
 * 对数据源及账号内的远端路径映射加锁，避免多个实例并发领取同一批文件。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Mapper
public interface KnowledgeSourceMapper extends BaseMapper<KnowledgeSourceEntity> {
    /**
     * 在短事务内领取到期或租约失效的数据源，跳过其他节点持有的锁。
     *
     * @return 当前任务，不存在时为空
     */
    @Select("""
            SELECT * FROM knowledge_data_source
            WHERE next_run_at <= now() AND (claim_id IS NULL OR lease_until <= now())
            ORDER BY next_run_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
            """)
    KnowledgeSourceEntity lockDue();

    /**
     * 查找当前账号已导入的同一来源文件。
     *
     * @param owner 账号标识
     * @param key 远端位置摘要
     * @return 文件标识，未导入时为空
     */
    @Select("""
            SELECT file_id FROM knowledge_source_file WHERE owner_account_id = #{owner}
            AND remote_key = #{key} FOR UPDATE
            """)
    UUID lockFile(@Param("owner") UUID owner, @Param("key") String key);

    /**
     * 记录首次上传的原文件，用于重复同步和其他知识库引用。
     *
     * @param owner 账号标识
     * @param key 远端位置摘要
     * @param fileId 文件标识
     */
    @Insert("""
            INSERT INTO knowledge_source_file(owner_account_id, remote_key, file_id)
            VALUES (#{owner}, #{key}, #{fileId})
            """)
    void mapFile(@Param("owner") UUID owner, @Param("key") String key, @Param("fileId") UUID fileId);
}
