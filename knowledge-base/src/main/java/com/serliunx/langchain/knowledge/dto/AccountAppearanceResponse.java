package com.serliunx.langchain.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 返回账号已保存的外观偏好，从未保存时四个字段均为空。
 *
 * @param themeMode 已保存的主题模式
 * @param accent 已保存的强调色
 * @param lightTheme 已保存的浅色主题
 * @param darkTheme 已保存的深色主题
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Schema(description = "账号外观偏好")
public record AccountAppearanceResponse(
        @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(description = "已保存的主题模式，从未保存时为空", allowableValues = {"system", "light", "dark"},
                nullable = true)
        String themeMode,
        @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(description = "已保存的强调色，从未保存时为空",
                allowableValues = {"blue", "violet", "teal", "rose", "amber", "indigo"}, nullable = true)
        String accent,
        @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(description = "已保存的浅色主题，从未保存时为空",
                allowableValues = {"default", "high-contrast"}, nullable = true)
        String lightTheme,
        @JsonInclude(JsonInclude.Include.ALWAYS)
        @Schema(description = "已保存的深色主题，从未保存时为空",
                allowableValues = {"default", "dimmed", "high-contrast"}, nullable = true)
        String darkTheme) {
}
