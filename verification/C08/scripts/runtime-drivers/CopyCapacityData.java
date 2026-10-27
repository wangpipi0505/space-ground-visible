import java.sql.*;import java.util.*;import java.security.*;import java.nio.charset.StandardCharsets;
/** 只复制隔离库业务数据，不复制DDL、索引、Flyway；逐表有序内容SHA一致后才交付最终容量采样。 */
public class CopyCapacityData {
 static String hash(Connection c,String table)throws Exception{
  MessageDigest digest=MessageDigest.getInstance("SHA-256");long count=0;
  try(Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT * FROM "+table+" ORDER BY "+(table.equals("ZG_CATALOG_STATE")?"CATALOG_TYPE_":"ID_"))){int n=r.getMetaData().getColumnCount();while(r.next()){count++;for(int i=1;i<=n;i++){String v=r.getString(i);byte[] b=(v==null?"<NULL>":v).getBytes(StandardCharsets.UTF_8);digest.update((b.length+":").getBytes(StandardCharsets.UTF_8));digest.update(b);}}}
  StringBuilder h=new StringBuilder();for(byte b:digest.digest())h.append(String.format("%02x",b));return count+":"+h;
 }
 public static void main(String[] a)throws Exception{
  try(Connection source=DriverManager.getConnection(a[0],"sa","");Connection dest=DriverManager.getConnection(a[1],"sa","")){
   dest.setAutoCommit(false);
   for(String table:new String[]{"ZG_CATALOG_IMPORT_BATCH","ZG_CATALOG_IMPORT_ROW","ZG_XZ_MANAGE_TARGET","ZG_CATALOG_CHANGE_LOG","ZG_CATALOG_STATE"}){
    String before=hash(source,table);try(Statement s=dest.createStatement()){s.executeUpdate("DELETE FROM "+table);}
    try(Statement s=source.createStatement();ResultSet r=s.executeQuery("SELECT * FROM "+table)){
     ResultSetMetaData m=r.getMetaData();int n=m.getColumnCount();List<String> names=new ArrayList<>(),marks=new ArrayList<>();for(int i=1;i<=n;i++){names.add(m.getColumnName(i));marks.add("?");}
     try(PreparedStatement p=dest.prepareStatement("INSERT INTO "+table+"("+String.join(",",names)+") VALUES("+String.join(",",marks)+")")){
      int rows=0;while(r.next()){for(int i=1;i<=n;i++){Object value=r.getObject(i);if(value instanceof Clob)value=r.getString(i);p.setObject(i,value);}p.addBatch();if(++rows%400==0)p.executeBatch();}p.executeBatch();
     }
    }
    String after=hash(dest,table);if(!before.equals(after))throw new AssertionError(table+" source="+before+" dest="+after);System.out.println("MATCH "+table+" "+after);
   }
   dest.commit();
  }
 }
}
