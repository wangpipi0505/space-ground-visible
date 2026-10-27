import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.catalog.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import java.nio.file.*;
/** C08独立纯解析计时，输入为已声明生成规则的20k CSV，不含数据库校验。 */
public class ParseCapacity {
 public static void main(String[] args)throws Exception {
  long start=System.nanoTime();ParsedFile parsed;
  try(java.io.InputStream in=Files.newInputStream(Paths.get(args[0]))){parsed=new CatalogFileParser(new ObjectMapper()).parse(in,"c08-20000.csv",CatalogType.TARGET,FileFormat.CSV,ImportMode.UPSERT,null);}
  double seconds=(System.nanoTime()-start)/1e9;
  if(parsed.getRows().size()!=20000||seconds>10)throw new AssertionError("rows="+parsed.getRows().size()+" seconds="+seconds);
  System.out.println("rows=20000 bytes="+parsed.getBytesRead()+" pureParseSeconds="+seconds+"; cold JVM includes ObjectMapper construction");
 }
}
