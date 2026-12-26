package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

/**
 * 返回本地外观向量召回结果及可检索图片的同步状态。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Schema(description="图像空间颜色相似度检索结果")
public record VisualLookupResult(
        @Schema(description="按外观余弦相似度降序排列的命中") List<Picture> records,
        @Schema(description="已建立外观特征的图片数量") long indexed,
        @Schema(description="待建立特征的图片数量") long pending,
        @Schema(description="原件读取失败或超出图像限制的数量") long failed) {

    @Schema(name="VisualPictureMatch",description="缩略空间色彩相似的图片来源")
    public record Picture(@Schema(description="文档引用") UUID documentId,
                          @Schema(description="文件名") String fileName,
                          @Schema(description="已发布的文件版本") int indexedVersion,
                          @Schema(description="空间颜色向量的余弦相似度，0 到 1") double similarity) {}
}
