package com.runisys.orbit.spacevisibility.application.space.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.*;
import java.nio.file.Paths;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** 开关控制整个导入运行资源；旧上下文不注册存储、执行器和服务。单实例恢复只在启动时执行一次。 */
@Configuration
@EnableConfigurationProperties(CatalogImportProperties.class)
@ConditionalOnProperty(prefix = "space.catalog.import", name = "enabled", havingValue = "true")
public class CatalogImportConfiguration {
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor catalogImportExecutor(CatalogImportProperties p) {
        AtomicInteger sequence = new AtomicInteger();
        return new ThreadPoolExecutor(
                p.getWorkerThreads(),
                p.getWorkerThreads(),
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<Runnable>(p.getQueueCapacity()),
                r -> new Thread(r, "catalog-import-" + sequence.incrementAndGet()),
                new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean
    public CatalogFileStorage catalogFileStorage(CatalogImportProperties p) {
        if (p.getStorageRoot() == null || p.getStorageRoot().trim().isEmpty())
            throw new IllegalArgumentException("启用导入必须配置storage-root");
        return new CatalogFileStorage(Paths.get(p.getStorageRoot()));
    }

    @Bean
    public CatalogRepository catalogRepository(
            JdbcTemplate jdbc, PlatformTransactionManager tx, ObjectMapper mapper) {
        return new CatalogRepository(jdbc, tx, mapper);
    }

    @Bean(initMethod = "recoverInterrupted")
    public CatalogImportService catalogImportService(
            CatalogRepository repository,
            CatalogFileStorage storage,
            CatalogFileParser parser,
            ObjectMapper mapper,
            @Qualifier("catalogImportExecutor") ThreadPoolExecutor catalogImportExecutor) {
        return new CatalogImportService(
                repository,
                storage,
                parser,
                new CatalogValidator(mapper),
                new CatalogReportWriter(mapper),
                catalogImportExecutor,
                mapper);
    }
}
