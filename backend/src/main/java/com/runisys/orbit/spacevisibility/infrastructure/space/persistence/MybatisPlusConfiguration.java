package com.runisys.orbit.spacevisibility.infrastructure.space.persistence;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.core.enums.SqlMethod;
import com.baomidou.mybatisplus.core.injector.AbstractMethod;
import com.baomidou.mybatisplus.core.injector.DefaultSqlInjector;
import com.baomidou.mybatisplus.core.injector.methods.Insert;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.toolkit.sql.SqlScriptUtils;
import com.baomidou.mybatisplus.extension.plugins.PaginationInterceptor;
import java.util.List;
import org.apache.ibatis.executor.keygen.Jdbc3KeyGenerator;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus分页拦截配置；根据既有mysql/dm标识选择方言，演示H2使用MySQL兼容模式。
 */
@Configuration
public class MybatisPlusConfiguration {

    /**
     * 当前使用的数据库类型标识（mysql 或 dm），默认 mysql；
     * 集成方切换达梦数据库时将 space.visibility.datasource.db-type 配置为 dm 即可。
     */
    private final String dbType;

    public MybatisPlusConfiguration(@Value("${space.visibility.datasource.db-type:mysql}") String dbType) {
        this.dbType = dbType;
    }

    /**
     * 注册 MyBatis-Plus 分页拦截器，使 Lambda 分页查询由数据库完成计数和切页；
     * 分页方言按配置的数据库类型选择，避免切换达梦时改动代码。
     *
     * @return 已配置分页能力的 MyBatis-Plus 拦截器
     */
    @Bean
    public PaginationInterceptor mybatisPlusInterceptor() {
        PaginationInterceptor interceptor = new PaginationInterceptor();
        interceptor.setDbType(resolveDbType());
        // 3.3.1 默认将每页截为 500 条。页大小继续由业务入口校验，插件维持原来的无限制行为。
        interceptor.setLimit(-1);
        return interceptor;
    }

    /**
     * 3.3.1 的 AUTO 插入始终省略主键，3.5.5 则允许提交已指定的目录主键。
     * 仅补齐这一插入差异，使已有数据导入和演示目录保留身份；未指定 ID 时仍由数据库生成并回填。
     */
    @Bean
    public DefaultSqlInjector sqlInjector() {
        return new DefaultSqlInjector() {
            @Override
            public List<AbstractMethod> getMethodList(Class<?> mapperClass) {
                List<AbstractMethod> methods = super.getMethodList(mapperClass);
                methods.replaceAll(method -> method instanceof Insert ? new ExplicitAutoIdInsert() : method);
                return methods;
            }
        };
    }

    /** 字段选择策略沿用框架表元数据，只为非空 AUTO 主键同时增加列和值。 */
    private static final class ExplicitAutoIdInsert extends Insert {
        @Override
        public MappedStatement injectMappedStatement(Class<?> mapperClass, Class<?> modelClass, TableInfo tableInfo) {
            if (tableInfo.getIdType() != IdType.AUTO) {
                return super.injectMappedStatement(mapperClass, modelClass, tableInfo);
            }
            String key = tableInfo.getKeyProperty();
            String condition = key + " != null";
            String columns = SqlScriptUtils.convertIf(tableInfo.getKeyColumn() + ",", condition, false)
                    + tableInfo.getAllInsertSqlColumnMaybeIf();
            String values = SqlScriptUtils.convertIf("#{" + key + "},", condition, false)
                    + tableInfo.getAllInsertSqlPropertyMaybeIf(null);
            String sql = String.format(SqlMethod.INSERT_ONE.getSql(), tableInfo.getTableName(),
                    SqlScriptUtils.convertTrim(columns, "(", ")", null, ","),
                    SqlScriptUtils.convertTrim(values, "(", ")", null, ","));
            SqlSource source = languageDriver.createSqlSource(configuration, sql, modelClass);
            return addInsertMappedStatement(mapperClass, modelClass, getMethod(SqlMethod.INSERT_ONE), source,
                    new Jdbc3KeyGenerator(), key, tableInfo.getKeyColumn());
        }
    }

    /** 将配置的数据库类型标识映射为 MyBatis-Plus 分页方言。 */
    private DbType resolveDbType() {
        if ("mysql".equalsIgnoreCase(dbType)) {
            return DbType.MYSQL;
        }
        if ("dm".equalsIgnoreCase(dbType)) {
            return DbType.DM;
        }
        throw new IllegalStateException("不支持的数据库类型: " + dbType + "（仅支持 mysql 或 dm）");
    }
}
