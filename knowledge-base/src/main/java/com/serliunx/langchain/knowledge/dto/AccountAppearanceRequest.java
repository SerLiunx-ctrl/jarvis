package com.serliunx.langchain.knowledge.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 接收当前账号需要保存的完整外观偏好。
 *
 * @param themeMode 主题模式
 * @param accent 强调色
 * @param lightTheme 浅色模式下的主题
 * @param darkTheme 深色模式下的主题
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "保存账号外观偏好的请求")
public record AccountAppearanceRequest(
        @Schema(description = "主题模式，分别表示跟随系统、浅色、深色",
                allowableValues = {"system", "light", "dark"}, requiredMode = Schema.RequiredMode.REQUIRED)
        String themeMode,
        @Schema(description = "强调色", allowableValues = {"blue", "violet", "teal", "rose", "amber", "indigo"},
                requiredMode = Schema.RequiredMode.REQUIRED)
        String accent,
        @Schema(description = "浅色模式下使用的主题", allowableValues = {"default", "high-contrast"},
                requiredMode = Schema.RequiredMode.REQUIRED)
        String lightTheme,
        @Schema(description = "深色模式下使用的主题", allowableValues = {"default", "dimmed", "high-contrast"},
                requiredMode = Schema.RequiredMode.REQUIRED)
        String darkTheme) {
}
