package com.serliunx.langchain.knowledge.metrics;

import com.serliunx.langchain.knowledge.mapper.KnowledgeSearchMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 按库和日期统计检索量，仅为未命中请求保存经脱敏、限长的问题摘要。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Slf4j
@Component
public class KnowledgeSearchActivityRecorder {

    private static final Pattern SECRET = Pattern.compile(
            "(?iu)bearer\\s+|authorization|password|passwd|api[ _-]?key|app[ _-]?key|secret|token|密码|口令|密钥|令牌"
                    + "|https?://|[a-z0-9._+/=-]{24,}");
    private static final Pattern CONTACT = Pattern.compile(
            "(?iu)[a-z0-9._%+-]+@[a-z0-9.-]+|\\+?\\d(?:[ \\-]?\\d){6,}[xX]?");
    private static final Pattern WHITESPACE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Z}]+");

    private final KnowledgeSearchMapper mapper;
    private final boolean storeMissedQuestions;

    KnowledgeSearchActivityRecorder(KnowledgeSearchMapper mapper,
                                    @Value("${jarvis.knowledge.search-metrics.store-missed-questions:true}") boolean store) {
        this.mapper = mapper;
        this.storeMissedQuestions = store;
    }

    /**
     * 保存一次已授权且成功返回的请求，记录失败不影响检索响应。
     *
     * @param owner 所属账号
     * @param libraries 本次请求涉及的全部知识库
     * @param question 原始问题
     * @param matched 请求是否返回至少一个结果
     */
    public void record(UUID owner, List<UUID> libraries, String question, boolean matched) {
        try {
            mapper.recordActivity(owner, libraries, matched ? "" : summary(question), matched ? 0 : 1);
        } catch (DataAccessException ex) {
            log.warn("问题统计写入失败，异常类型为 {}", ex.getClass().getSimpleName());
        }
    }

    String summary(String question) {
        if (!storeMissedQuestions) return "（未记录问题内容）";
        String text = WHITESPACE.matcher(question).replaceAll(" ").strip();
        if (SECRET.matcher(text).find()) return "（已隐藏可能含凭据的问题）";
        text = CONTACT.matcher(text).replaceAll("〔已隐藏〕");
        return text.codePointCount(0, text.length()) <= 160 ? text : text.substring(0, text.offsetByCodePoints(0, 159)) + "…";
    }

    /**
     * 每天清理超过保留期的历史问题摘要和检索量。
     */
    @Scheduled(cron = "0 30 3 * * *", zone = "UTC")
    public void pruneActivity() {
        mapper.pruneActivity();
    }
}
