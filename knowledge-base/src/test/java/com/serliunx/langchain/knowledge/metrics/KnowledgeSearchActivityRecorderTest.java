package com.serliunx.langchain.knowledge.metrics;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证未命中问题摘要的隐私开关、脱敏和 Unicode 长度边界。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class KnowledgeSearchActivityRecorderTest {

    @Test
    void canDisableQuestionSummaries() {
        var recorder = new KnowledgeSearchActivityRecorder(null, false);
        assertThat(recorder.summary("普通问题")).isEqualTo("（未记录问题内容）");
    }

    @Test
    void hidesCredentialsContactsAndControlCharactersBeforeTruncating() {
        var recorder = new KnowledgeSearchActivityRecorder(null, true);
        assertThat(recorder.summary("短问题\n\t下一行")).isEqualTo("短问题 下一行");
        assertThat(recorder.summary("查询 138-0000-0000 以及 user@company.org")).isEqualTo("查询 〔已隐藏〕 以及 〔已隐藏〕");
        assertThat(recorder.summary("X-App-Key: sample")).doesNotContain("sample");
        assertThat(recorder.summary("Bearer dummy")).doesNotContain("dummy");
        assertThat(recorder.summary("参考 https://example.org/path?key=value")).doesNotContain("value");
        String longText = recorder.summary("𠮷".repeat(180));
        assertThat(longText).isEqualTo("𠮷".repeat(159) + "…");
    }
}
