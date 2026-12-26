package com.serliunx.langchain.knowledge.index;

import java.util.Locale;

/**
 * 统一构造文档切片和问题的向量输入，并区分存量索引与带标题上下文的索引。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
public final class KnowledgeEmbeddingInput {

    public static final int RAW_VERSION = 1;
    public static final int CONTEXT_VERSION = 2;

    private KnowledgeEmbeddingInput() {
    }

    /**
     * 根据索引输入版本，为文档向量补充切片标题和模型要求的任务前缀。
     *
     * @param version 文档保存的向量输入版本
     * @param model 当前使用的向量模型名称
     * @param headingPath 切片标题路径，可为空
     * @param content 原始切片正文
     * @return 提供给模型的文档输入
     */
    public static String document(int version, String model, String headingPath, String content) {
        if (version == RAW_VERSION) {
            return content;
        }
        String context = headingPath == null || headingPath.isBlank() ? content : headingPath + "\n\n" + content;
        return isNomicTextModel(model) ? "search_document: " + context : context;
    }

    /**
     * 根据目标索引的输入版本生成与文档向量匹配的问题输入。
     *
     * @param version 目标索引保存的向量输入版本
     * @param model 当前使用的向量模型名称
     * @param question 用户输入的问题
     * @return 提供给模型的检索输入
     */
    public static String query(int version, String model, String question) {
        return version == CONTEXT_VERSION && isNomicTextModel(model) ? "search_query: " + question : question;
    }

    private static boolean isNomicTextModel(String model) {
        String name = model.substring(model.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        return name.equals("nomic-embed-text") || name.startsWith("nomic-embed-text:")
                || name.startsWith("nomic-embed-text-v");
    }
}
