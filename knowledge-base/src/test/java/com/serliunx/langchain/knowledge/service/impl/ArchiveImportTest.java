package com.serliunx.langchain.knowledge.service.impl;

import com.serliunx.langchain.framework.common.web.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

import static org.assertj.core.api.Assertions.*;

/**
 * 验证归档目录保存、路径拒绝和预检失败时不提交任何文件。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
class ArchiveImportTest {
    @TempDir Path folder;

    private Path zip(String... names) throws IOException {
        var path=folder.resolve("sample.zip");
        try (var archive=new ZipOutputStream(Files.newOutputStream(path))) {
            for (String name:names) {
                archive.putNextEntry(new ZipEntry(name));
                archive.write("hello".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                archive.closeEntry();
            }
        }
        return path;
    }

    @Test
    void validatesAllPathsBeforeImport() throws IOException {
        var added=new ArrayList<String>();
        ArchiveImport.Importer save=(name,path,size,data)->{
            added.add(path+"/"+name);
            return UUID.randomUUID();
        };
        for (String key:List.of("../x.txt","a/../x.txt","a.zip","/absolute.txt","C:\\x.txt")) {
            var bad=zip("demo.txt",key);
            assertThatThrownBy(()->ArchiveImport.read(bad,64,save)).isInstanceOf(ApiException.class);
            assertThat(added).isEmpty();
        }
        var ok=zip("手册/安装.txt");
        assertThatThrownBy(()->ArchiveImport.read(ok,3,save)).isInstanceOf(ApiException.class);
        assertThat(ArchiveImport.read(ok,64,save)).hasSize(1);
        assertThat(added).containsExactly("手册/安装.txt");
    }
}
