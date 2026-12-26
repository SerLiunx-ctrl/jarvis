package com.serliunx.langchain.knowledge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * 映射 PostgreSQL 账号表，默认查询排除密码哈希。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Getter
@Setter
@TableName("account")
public class AccountEntity {

    @TableId(type = IdType.AUTO)
    private UUID id;

    private String username;

    @TableField(select = false)
    private String passwordHash;

    private OffsetDateTime createdAt;

    private OffsetDateTime lastLoginAt;

    private Boolean enabled;

    private Long policyVersion;

    @TableField(select = false)
    private String appearanceThemeMode;

    @TableField(select = false)
    private String appearanceAccent;

    @TableField(select = false)
    private String appearanceLightTheme;

    @TableField(select = false)
    private String appearanceDarkTheme;
}
