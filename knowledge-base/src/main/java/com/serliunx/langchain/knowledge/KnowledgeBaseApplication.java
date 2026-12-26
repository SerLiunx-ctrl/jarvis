package com.serliunx.langchain.knowledge;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 知识库服务的 Spring Boot 启动入口，负责加载应用配置并启用定时任务支持。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/24
 */
@Slf4j
@EnableScheduling
@SpringBootApplication
public class KnowledgeBaseApplication {

    /** 将启动参数交给 Spring Boot，使独立端口与存储覆盖配置生效。 */
    public static void main(String[] args) {
        SpringApplication.run(KnowledgeBaseApplication.class, args);
    }
}
