package com.serliunx.langchain.knowledge.index;

import com.serliunx.langchain.framework.common.web.ApiException;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.*;

/**
 * 验证单色图片特征维度、亮度区分和异常输入拒绝。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class VisualLookupFeaturesTest {

    @Test
    void separatesLightnessAndHandlesTinyImages() throws IOException {
        float[] black=features(Color.BLACK), white=features(Color.WHITE), blue=features(Color.BLUE);
        assertThat(black).hasSize(384);
        assertThat(white).hasSize(384);
        assertThat(blue).isNotEqualTo(black);
        for(int i=0;i<384;i++) {
            assertThat(black[i]+white[i]).isEqualTo(1);
            assertThat(black[i]*white[i]).isZero();
        }
    }

    @Test
    void invalidHeaderDoesNotReachDecoder() {
        assertThatThrownBy(()->VisualLookupFeatures.extract(new ByteArrayInputStream(new byte[16])))
                .isInstanceOf(ApiException.class);
    }

    private static float[] features(Color color) throws IOException {
        BufferedImage sample=new BufferedImage(1,1,BufferedImage.TYPE_INT_RGB);
        sample.setRGB(0,0,color.getRGB());
        try(var out=new ByteArrayOutputStream()) {
            ImageIO.write(sample,"png",out);
            return VisualLookupFeatures.extract(new ByteArrayInputStream(out.toByteArray()));
        } finally {
            sample.flush();
        }
    }
}
