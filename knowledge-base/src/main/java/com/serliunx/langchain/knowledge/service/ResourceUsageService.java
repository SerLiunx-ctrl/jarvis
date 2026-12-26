package com.serliunx.langchain.knowledge.service;

import java.util.Map;
import java.util.UUID;

/**
 * 管理按账号共享的资源使用量，平台调用、应用调用和后台任务使用同一本台账。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface ResourceUsageService {

    /** 扣减一次当日检索额度，达到上限时拒绝执行。 */
    void search(UUID accountId);

    /** 校验识别权限并为实际需要识别的一页图像扣减当日额度。 */
    void ocrPage(UUID accountId);

    /** 在调用方事务中扣减账号名下全部应用共用的分钟和日额度，返回失败时调用方须回滚。 */
    boolean openCall(UUID accountId);

    /** 在写入原件之前预占容量和可选的文件名额，事务结束时清理预占。 */
    void reserveFile(UUID accountId, UUID objectId, long bytes, boolean newFile);

    /** 返回已提交资源、上传预占和当前周期用量。 */
    Map<String, Long> usage(UUID accountId);

    /** 依据数据库原始记录校正台账并回收过期预占。 */
    void reconcile();
}
