package com.serliunx.langchain.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.knowledge.dto.AccountAppearanceRequest;
import com.serliunx.langchain.knowledge.dto.AccountAppearanceResponse;
import com.serliunx.langchain.knowledge.entity.AccountEntity;
import com.serliunx.langchain.knowledge.mapper.AccountMapper;
import com.serliunx.langchain.knowledge.service.AccountAppearanceService;
import com.serliunx.langchain.knowledge.service.AuthApiCode;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.UUID;

/**
 * 按账号读取外观偏好，并在单次更新中保存全部外观字段。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/25
 */
@Service
public class AccountAppearanceServiceImpl implements AccountAppearanceService {

    private static final Set<String> THEME_MODES = Set.of("system", "light", "dark");
    private static final Set<String> ACCENTS = Set.of("blue", "violet", "teal", "rose", "amber", "indigo");
    private static final Set<String> LIGHT_THEMES = Set.of("default", "high-contrast");
    private static final Set<String> DARK_THEMES = Set.of("default", "dimmed", "high-contrast");

    private final AccountMapper accountMapper;

    /**
     * 创建读取和保存账号外观的服务。
     *
     * @param accountMapper 用于访问当前账号记录的 Mapper
     */
    public AccountAppearanceServiceImpl(AccountMapper accountMapper) {
        this.accountMapper = accountMapper;
    }

    /**
     * 只读取当前账号的外观字段，保留未保存的空值。
     *
     * {@inheritDoc}
     */
    @Override
    public AccountAppearanceResponse find(UUID accountId) {
        var account = accountMapper.selectOne(Wrappers.<AccountEntity>lambdaQuery()
                .select(AccountEntity::getId, AccountEntity::getAppearanceThemeMode, AccountEntity::getAppearanceAccent,
                        AccountEntity::getAppearanceLightTheme, AccountEntity::getAppearanceDarkTheme)
                .eq(AccountEntity::getId, accountId));
        if (account == null) {
            throw accountNotFound();
        }
        return new AccountAppearanceResponse(account.getAppearanceThemeMode(), account.getAppearanceAccent(),
                account.getAppearanceLightTheme(), account.getAppearanceDarkTheme());
    }

    /**
     * 校验偏好取值后，以同一条更新语句保存四个字段。
     *
     * {@inheritDoc}
     */
    @Override
    public AccountAppearanceResponse update(UUID accountId, AccountAppearanceRequest request) {
        String themeMode = request.themeMode();
        String accent = request.accent();
        String lightTheme = request.lightTheme();
        String darkTheme = request.darkTheme();
        if (themeMode == null || !THEME_MODES.contains(themeMode)) {
            throw invalidSetting("主题模式须为跟随系统、浅色或深色");
        }
        if (accent == null || !ACCENTS.contains(accent)) {
            throw invalidSetting("强调色无效");
        }
        if (lightTheme == null || !LIGHT_THEMES.contains(lightTheme)) {
            throw invalidSetting("浅色主题须为默认或高对比");
        }
        if (darkTheme == null || !DARK_THEMES.contains(darkTheme)) {
            throw invalidSetting("深色主题须为默认、柔和或高对比");
        }

        int changed = accountMapper.update(Wrappers.<AccountEntity>lambdaUpdate()
                .eq(AccountEntity::getId, accountId)
                .set(AccountEntity::getAppearanceThemeMode, themeMode)
                .set(AccountEntity::getAppearanceAccent, accent)
                .set(AccountEntity::getAppearanceLightTheme, lightTheme)
                .set(AccountEntity::getAppearanceDarkTheme, darkTheme));
        if (changed == 0) {
            throw accountNotFound();
        }
        return new AccountAppearanceResponse(themeMode, accent, lightTheme, darkTheme);
    }

    private static KnowledgeApiException invalidSetting(String message) {
        return new KnowledgeApiException(HttpStatus.BAD_REQUEST, CommonApiCode.INVALID_REQUEST, message);
    }

    private static KnowledgeApiException accountNotFound() {
        return new KnowledgeApiException(HttpStatus.NOT_FOUND, AuthApiCode.ACCOUNT_NOT_FOUND, "账号不存在");
    }
}
