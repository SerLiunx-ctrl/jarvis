package com.serliunx.langchain.knowledge.index;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.*;
import java.util.Set;

import static com.serliunx.langchain.knowledge.service.AdministrationCode.INVALID;

/**
 * 提取本地空间颜色向量，用于按色调、明暗与构图寻找近似图片，不涉及模型连接。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
public final class VisualLookupFeatures {
    private VisualLookupFeatures() {}

    /** 检查文件头和像素上限，将 8 × 8 个图像分区的 RGB 正反通道均值映射为 384 维向量。 */
    public static float[] extract(InputStream input) throws IOException {
        int limit=12*1024*1024;
        byte[] data=input.readNBytes(limit+1);
        if(data.length>limit) throw INVALID.error("图片不能大于 12 MiB");
        try(var source=new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var readers=ImageIO.getImageReaders(source);
            if(!readers.hasNext()) throw INVALID.error("请提供有效的 JPEG 或 PNG 图片");
            var reader=readers.next();
            try {
                reader.setInput(source);
                if(!Set.of("JPEG","PNG").contains(reader.getFormatName().toUpperCase(java.util.Locale.ROOT))) {
                    throw INVALID.error("仅支持 JPEG 和 PNG 图片");
                }
                int width=reader.getWidth(0),height=reader.getHeight(0);
                if(width<1 || height<1 || width>20000 || height>20000 || (long)width*height>16_000_000) {
                    throw INVALID.error("图片像素超限");
                }
                var options=reader.getDefaultReadParam();
                options.setSourceSubsampling(Math.max(1,width/256),Math.max(1,height/256),0,0);
                var image=reader.read(0,options);
                try {
                    int w=image.getWidth(),h=image.getHeight();
                    float[] features=new float[384];
                    for(int row=0;row<8;row++) for(int col=0;col<8;col++) {
                        int offset=(row*8+col)*6;
                        int count=0;
                        for(int y=row*h/8;y<Math.max(row*h/8+1,(row+1)*h/8);y++) {
                            for(int x=col*w/8;x<Math.max(col*w/8+1,(col+1)*w/8);x++) {
                                int pixel=image.getRGB(x,y);
                                float opacity=(pixel>>>24)/255f;
                                for(int i=0;i<3;i++) {
                                    int channel=(pixel>>>(8*i)) & 255;
                                    features[offset+i]+=channel/255f*opacity+(1-opacity);
                                }
                                count++;
                            }
                        }
                        for(int i=0;i<3;i++) {
                            features[offset+i]/=count;
                            features[offset+i+3]=1-features[offset+i];
                        }
                    }
                    return features;
                } finally {
                    image.flush();
                }
            } finally {
                reader.dispose();
            }
        }
    }

    /** 返回由内部数值组成的 pgvector 绑定文本。 */
    public static String literal(float[] features) {
        return java.util.Arrays.toString(features);
    }
}
