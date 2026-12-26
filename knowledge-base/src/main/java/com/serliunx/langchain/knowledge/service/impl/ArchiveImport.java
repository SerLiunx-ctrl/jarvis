package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.ApiException;
import com.serliunx.langchain.knowledge.dto.Processing.Imported;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.*;
import static com.serliunx.langchain.knowledge.service.AdministrationCode.INVALID;

/**
 * 校验 ZIP 路径和展开预算，只将内容作为输入流读取，不会按用户路径写入文件系统。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
final class ArchiveImport {
    static final int MAX_BYTES=64*1024*1024;

    private ArchiveImport() {}

    interface Importer {
        /** 为单个文件提交独立事务。 */
        UUID add(String name, String folder, long size, InputStream data);
    }

    static List<Imported> read(Path path,int maxItem,Importer importer) {
        try (var zip=new ZipFile(path.toFile())) {
            if (zip.size()>250) throw INVALID.error("ZIP 内文件和目录总数不能超过 250 个");
            var entries=validate(zip,maxItem);
            var results=new ArrayList<Imported>();
            for (var item:entries) {
                var key=item.getName();
                int slash=key.lastIndexOf('/');
                try (var stream=zip.getInputStream(item)) {
                    var id=importer.add(key.substring(slash+1),slash<0?"":key.substring(0,slash),item.getSize(),stream);
                    results.add(new Imported(key,id,null));
                } catch (ApiException problem) {
                    results.add(new Imported(key,null,problem.getReason()));
                } catch (IOException | RuntimeException problem) {
                    var quota=com.serliunx.langchain.knowledge.service.ResourceQuotaCode.detect(problem);
                    results.add(new Imported(key,null,quota==null?"导入文件失败，请检查格式或剩余额度":quota.getReason()));
                }
            }
            return List.copyOf(results);
        } catch (IOException | IllegalArgumentException e) {
            throw INVALID.error("请选择未加密且文件名使用 UTF-8 编码的完整 ZIP 压缩包");
        }
    }

    private static List<ZipEntry> validate(ZipFile zip,int maxItem) throws IOException {
        var entries=new ArrayList<ZipEntry>();
        var names=new HashSet<String>();
        var buffer=new byte[16384];
        long total=0;
        var it=zip.entries();
        while (it.hasMoreElements()) {
            ZipEntry entry=it.nextElement();
            String name=entry.getName();
            if (name.startsWith("/") || name.contains("\\") || name.contains(":") || name.length()>400
                    || name.codePoints().anyMatch(Character::isISOControl) || !names.add(name)
                    || Arrays.stream(name.split("/")).anyMatch(part->part.isBlank() || part.equals(".") || part.equals(".."))) {
                throw INVALID.error("ZIP 内有重复或不合法的文件路径");
            }
            if (entry.isDirectory()) continue;
            int slash=name.lastIndexOf('/');
            if (slash>160 || name.endsWith("/") || entry.getSize()<=0 || entry.getSize()>maxItem
                    || entry.getSize()>MAX_BYTES-total || entries.size()>=100) throw INVALID.error("ZIP 最多 100 份非空文件，展开上限 64 MiB，目录最多 160 字符");
            KnowledgeFileServiceImpl.inferFormat(name.substring(slash+1));
            var crc=new CRC32();
            long size=0;
            try (var stream=zip.getInputStream(entry)) {
                for (int n;(n=stream.read(buffer))!=-1;) {
                    size+=n;
                    if (size>entry.getSize()) throw INVALID.error("ZIP 展开长度异常");
                    crc.update(buffer,0,n);
                }
            }
            if (size!=entry.getSize() || crc.getValue()!=entry.getCrc()) throw INVALID.error("ZIP 内容校验未通过");
            entries.add(entry);
            total+=size;
        }
        if (entries.isEmpty()) throw INVALID.error("ZIP 不包含可上传的文件");
        return entries;
    }
}
