package com.runisys.orbit.spacevisibility.api.space.catalog;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.catalog.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import java.io.*;import java.nio.charset.StandardCharsets;
/** 只在独立128MiB JVM中探测raw精确输出，不接HTTP/demo；OOM以受控退出码23记录。 */
public class NumericBoundaryProbe {
 public static void main(String[] args)throws Exception {
  String json="{\"schemaVersion\":\"1.0\",\"catalogType\":\"TARGET\",\"items\":[{\"catalogKey\":\"C08-NUMERIC\",\"weightKg\":"+args[0]+"}]}";
  try {
   ParsedFile file=new CatalogFileParser(new ObjectMapper()).parse(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)),"c08-numeric.json",CatalogType.TARGET,FileFormat.JSON,ImportMode.UPSERT,null);
   System.out.println("PARSED rawClass="+file.getRows().get(0).getRaw().get("weightKg").getClass().getSimpleName()+" rawSerialized="+file.getRows().get(0).getRaw().toString()+" normalized="+file.getRows().get(0).getNormalized().toString()+" issues="+file.getRows().get(0).getIssues().size());System.out.flush();
   try {CatalogJson.exact(file.getRows().get(0).getRaw());System.out.println("SAFE_RAW_OUTPUT");}catch(RuntimeException e){System.out.println("RAW_EXACT_EXCEPTION "+e.getClass().getSimpleName());}
   String persisted=new ObjectMapper().writeValueAsString(file.getRows().get(0).getRaw());
   CatalogJson.exact(new ObjectMapper().readTree(persisted));System.out.println("SAFE_PERSISTED_RAW_OUTPUT");
  } catch(CatalogException error){System.out.println("EXPLICIT_RESOURCE_REJECTION "+error.getCode()+" HTTP"+error.getHttpStatus());System.exit("NUMBER_LIMIT".equals(error.getCode())?0:3);}
  catch(OutOfMemoryError error){System.out.println("CONTROLLED_OOM_IN_ISOLATED_128M_JVM");System.exit(23);}
 }
}
