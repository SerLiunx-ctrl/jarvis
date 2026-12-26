package com.serliunx.langchain.knowledge.service;

import com.serliunx.langchain.knowledge.dto.KnowledgeSearchResponse;
import com.serliunx.langchain.knowledge.dto.VisualLookupResult;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

/**
 * 使用指定库的图片识别和检索策略，查找相同语义的图片原文。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public interface VisualLookupService {
    /** 使用本地空间颜色向量搜索外观相近的已发布图片。 */
    VisualLookupResult appearance(UUID owner,UUID library,InputStream sample,Integer topK) throws IOException;

    /** 不保存样图，按当前库的识别、向量与召回参数检索图片文档。 */
    KnowledgeSearchResponse search(UUID owner, UUID library, InputStream sample, Integer topK) throws IOException;
}
