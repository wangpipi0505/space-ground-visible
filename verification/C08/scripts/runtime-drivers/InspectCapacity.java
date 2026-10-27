import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.datasource.*;
import java.util.*;
/** 对最终容量库实际repository完整SELECT做EXPLAIN，并核原索引/迁移/计数，不作DDL。 */
public class InspectCapacity {
 public static void main(String[] a)throws Exception {
  DriverManagerDataSource ds=new DriverManagerDataSource(a[0],"sa","");JdbcTemplate base=new JdbcTemplate(ds);ObjectMapper json=new ObjectMapper();
  System.out.println("MIGRATIONS "+json.writeValueAsString(base.queryForList("SELECT VERSION FROM flyway_schema_history ORDER BY INSTALLED_RANK")));
  System.out.println("INDEXES "+json.writeValueAsString(base.queryForList("SELECT INDEX_NAME,COLUMN_NAME,ORDINAL_POSITION FROM INFORMATION_SCHEMA.INDEXES WHERE TABLE_NAME IN ('zg_xz_manage_target','zg_catalog_change_log') ORDER BY TABLE_NAME,INDEX_NAME,ORDINAL_POSITION")));
  JdbcTemplate observed=new JdbcTemplate(ds){public <T>List<T>query(String sql,RowMapper<T> rm,Object...args){
   if(sql.contains("JOIN (SELECT")){System.out.println("ACTUAL_SQL "+sql);System.out.println("ACTUAL_ARGS "+Arrays.toString(args));System.out.println("ACTUAL_PLAN "+base.queryForObject("EXPLAIN "+sql,String.class,args));}
   return super.query(sql,rm,args);
  }};
  CatalogWriteRepository r=new CatalogWriteRepository(observed,new DataSourceTransactionManager(ds),json);
  CatalogWriteModels.Query q=new CatalogWriteModels.Query();q.pageNumber=1000;q.pageSize=50;
  System.out.println("TARGET_PAGE "+r.items(CatalogType.TARGET,q).get("total"));
  CatalogWriteModels.ChangeQuery c=new CatalogWriteModels.ChangeQuery();c.type=CatalogType.TARGET;c.pageNumber=1000;c.pageSize=50;
  System.out.println("AUDIT_PAGE "+r.changes(c).get("total"));
  if(base.queryForObject("SELECT COUNT(*) FROM ZG_XZ_MANAGE_TARGET",Long.class)!=100000||base.queryForObject("SELECT COUNT(*) FROM ZG_CATALOG_CHANGE_LOG",Long.class)!=100000)throw new AssertionError();
 }
}
