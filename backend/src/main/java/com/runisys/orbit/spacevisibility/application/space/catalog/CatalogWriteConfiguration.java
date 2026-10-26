package com.runisys.orbit.spacevisibility.application.space.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.CatalogWriteRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** 轻量内部读写服务可供C05消费；无文件、线程和启动恢复副作用，上传资源仍由原enabled开关创建。 */
@Configuration
public class CatalogWriteConfiguration {
    @Bean
    public CatalogWriteRepository catalogWriteRepository(
            JdbcTemplate jdbc, PlatformTransactionManager manager, ObjectMapper mapper) {
        return new CatalogWriteRepository(jdbc, manager, mapper);
    }

    @Bean
    public CatalogWriteService catalogWriteService(
            CatalogWriteRepository repository,
            ObjectMapper mapper,
            ApplicationEventPublisher publisher) {
        return new CatalogWriteService(repository, mapper, publisher);
    }

    @Bean
    public CatalogReadService catalogReadService(CatalogWriteRepository repository) {
        return new CatalogReadService(repository);
    }
}
