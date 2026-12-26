package com.serliunx.langchain.knowledge.service.impl;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证相邻切片按 Unicode 码点处理重叠，保留用户手工改写的内容。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class IndexWorkspaceServiceImplTest {
    @Test
    void mergesOnlyMatchingOverlaps() {
        assertThat(IndexWorkspaceServiceImpl.mergeContent("开头😀末", "😀末正文", 2)).isEqualTo("开头😀末正文");
        assertThat(IndexWorkspaceServiceImpl.mergeContent("开头😀末", "末正文", 2)).isEqualTo("开头😀末\n末正文");
        assertThat(IndexWorkspaceServiceImpl.mergeContent("同", "同", 1)).isEqualTo("同\n同");
        assertThat(IndexWorkspaceServiceImpl.mergeContent("开头", "头尾", 0)).isEqualTo("开头\n头尾");
    }
}
