ALTER TABLE account
    ADD COLUMN appearance_theme_mode TEXT,
    ADD COLUMN appearance_accent TEXT,
    ADD COLUMN appearance_light_theme TEXT,
    ADD COLUMN appearance_dark_theme TEXT,
    ADD CONSTRAINT chk_account_appearance_theme_mode
        CHECK (appearance_theme_mode IN ('system', 'light', 'dark')),
    ADD CONSTRAINT chk_account_appearance_accent
        CHECK (appearance_accent IN ('blue', 'violet', 'teal', 'rose', 'amber', 'indigo')),
    ADD CONSTRAINT chk_account_appearance_light_theme
        CHECK (appearance_light_theme IN ('default', 'high-contrast')),
    ADD CONSTRAINT chk_account_appearance_dark_theme
        CHECK (appearance_dark_theme IN ('default', 'dimmed', 'high-contrast')),
    ADD CONSTRAINT chk_account_appearance_complete
        CHECK (num_nonnulls(appearance_theme_mode, appearance_accent, appearance_light_theme, appearance_dark_theme)
               IN (0, 4));
