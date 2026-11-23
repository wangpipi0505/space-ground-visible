package com.runisys.orbit.spacevisibility;

import com.runisys.orbit.spacevisibility.infrastructure.common.web.TomcatProtocolCustomizer;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;

/**
 * 统一 Spring Boot 启动入口；扫描空间及正式弹道Web分层，数据库与外置Orekit数据按配置初始化。
 * 生产计算经HTTP服务执行，弹道原兼容类不注册第二套Controller或桌面窗口。
 */
@SpringBootApplication
@MapperScan("com.runisys.orbit.spacevisibility.infrastructure.space.persistence.mapper")
public class SpaceTargetVisibleApplication {

    public static void main(String[] args) {
        SpringApplication.run(SpaceTargetVisibleApplication.class, args);
    }

    /**
     * 使用 Boot 的迁移扩展点保留现有 Flyway 7.15 迁移脚本及历史校验。
     * Boot 2.2.5 的默认初始化器引用旧版 migrate() 的 int 返回签名，
     * 此处由当前 Flyway API 执行迁移，避免二进制方法签名不兼容导致启动失败。
     */
    @Bean
    public FlywayMigrationStrategy flywayMigrationStrategy() {
        return flyway -> {
            flyway.migrate();
        };
    }

    /**
     * 为存在 JDK NIO 回环限制的本机部署提供可选的 NIO2 连接器切换入口。
     * 默认配置为空，故常规部署仍使用 Spring Boot 原有的 Tomcat NIO 连接器。
     */
    @Bean
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> tomcatProtocolCustomizer(
            @Value("${space.visibility.runtime.tomcat-protocol:}") String tomcatProtocol) {
        return new TomcatProtocolCustomizer(tomcatProtocol);
    }
}
