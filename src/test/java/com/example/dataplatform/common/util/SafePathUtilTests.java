package com.example.dataplatform.common.util;

import com.example.dataplatform.common.exception.BusinessException;
import com.example.dataplatform.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SafePathUtilTests {
    @Test
    void sanitizesInvalidFileNameCharacters() {
        assertThat(SafePathUtil.sanitizeName("验收:报告/v1.4?")).isEqualTo("验收_报告_v1.4_");
    }

    @ParameterizedTest
    @ValueSource(strings = {".", ".."})
    void replacesRelativePathSegmentsWithUntitled(String name) {
        assertThat(SafePathUtil.sanitizeName(name)).isEqualTo("untitled");
    }

    @Test
    void resolvesOutputRootUnderRequestedDirectory() {
        Path outputRoot = SafePathUtil.resolveOutputRoot("E:/exports/dingtalk", "exp_001");

        assertThat(outputRoot.toString().replace('\\', '/')).endsWith("E:/exports/dingtalk");
        assertThat(outputRoot.toString().replace('\\', '/')).doesNotEndWith("/exp_001");
    }

    @Test
    void rejectsTraversalInOutputDirectory() {
        assertThatThrownBy(() -> SafePathUtil.resolveOutputRoot("../exports", "exp_001"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.LOCAL_OUTPUT_PATH_INVALID);
    }
}
