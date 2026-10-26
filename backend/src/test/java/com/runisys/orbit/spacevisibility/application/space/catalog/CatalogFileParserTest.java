package com.runisys.orbit.spacevisibility.application.space.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.zip.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static org.assertj.core.api.Assertions.*;

/** 只通过真实文件入口验证；TLE 基准来自既有 WinToolDownlinkReferenceTest 的 54699 两行。 */
class CatalogFileParserTest {
    private final CatalogFileParser parser = new CatalogFileParser(new ObjectMapper());
    private static final String L1 = "1 54699U 22169A   26222.92719756 -.00000049  00000-0  34238-4 0  9991";
    private static final String L2 = "2 54699  59.9959  59.5305 0002059 300.6111  59.4721 14.29555684191183";
    private ParsedFile text(String value, FileFormat format) {
        return parse(value.getBytes(StandardCharsets.UTF_8), format);
    }
    private ParsedFile parse(byte[] value, FileFormat format) {
        return parser.parse(new ByteArrayInputStream(value), "test." + (format == FileFormat.EXCEL ? "xlsx" : format.name().toLowerCase()),
                CatalogType.TARGET, format, ImportMode.UPSERT, null);
    }
    private ObjectNode patch(ParsedFile file) { return file.getRows().get(0).getNormalized(); }
    private void code(ParsedFile file, String code) {
        assertThat(file.getRows().stream().flatMap(r -> r.getIssues().stream()).map(Issue::getCode)).contains(code);
    }
    private void rejects(byte[] value, FileFormat format, String code) {
        assertThatThrownBy(() -> parse(value, format)).isInstanceOf(CatalogException.class)
                .extracting(e -> ((CatalogException)e).getCode()).isEqualTo(code);
    }
    private String json(String items) { return "{\"schemaVersion\":\"1.0\",\"catalogType\":\"TARGET\",\"items\":" + items + "}"; }

    @Test void csvPreservesThreeStatesAndConvertsExactlyOnce() {
        ParsedFile f = text("catalogKey,semiMajorAxisKm,comment\nTGT-1,7000.123,\n", FileFormat.CSV);
        assertThat(patch(f).has("name")).isFalse();
        assertThat(patch(f).get("comment").isNull()).isTrue();
        assertThat(patch(f).get("semiMajorAxisM").decimalValue()).isEqualByComparingTo("7000123.000000");
        assertThat(patch(f).has("semiMajorAxisKm")).isFalse();
        assertThat(f.getRows().get(0).getRaw().get("semiMajorAxisKm").asText()).isEqualTo("7000.123");
        assertThat(f.getBytesRead()).isEqualTo(51);
    }
    @Test void csvHandlesBomCommentsQuotedCommasEscapesAndPhysicalRows() {
        ParsedFile f = text("\uFEFF#comment\r\ncatalogKey,name,comment\r\nTGT-1,\"a,b\",\"one\r\ntwo \"\"quoted\"\" #text\"\r\n#skip\r\nTGT-2,ok,yes", FileFormat.CSV);
        assertThat(f.getRows()).hasSize(2);
        assertThat(f.getRows().get(0).getRowNo()).isEqualTo(3);
        assertThat(f.getRows().get(1).getRowNo()).isEqualTo(6);
        assertThat(patch(f).get("name").asText()).isEqualTo("a,b");
        assertThat(patch(f).get("comment").asText()).contains("one\r\ntwo \"quoted\" #text");
    }
    @Test void csvMissingTrailingCellsClearAndMissingColumnsStayAbsent() {
        ObjectNode n = patch(text("catalogKey,comment\nTGT-1\n", FileFormat.CSV));
        assertThat(n.get("comment").isNull()).isTrue(); assertThat(n.has("name")).isFalse();
    }
    @Test void csvRejectsDuplicateEmptyAndUnknownOnlyHeaders() {
        for (String header : Arrays.asList("catalogKey,catalogKey", "catalogKey,", "mystery"))
            rejects((header + "\nx,y").getBytes(StandardCharsets.UTF_8), FileFormat.CSV, "INVALID_HEADER");
    }
    @Test void csvRejectsMalformedQuotesNulAndInvalidUtf8() {
        rejects("catalogKey\n\"unterminated".getBytes(StandardCharsets.UTF_8), FileFormat.CSV, "INVALID_CSV");
        rejects("catalogKey\nabc\"x".getBytes(StandardCharsets.UTF_8), FileFormat.CSV, "INVALID_CSV");
        rejects("catalogKey\nTGT-\0".getBytes(StandardCharsets.UTF_8), FileFormat.CSV, "NUL_CHARACTER");
        rejects(new byte[] {(byte)0xc3, 0x28}, FileFormat.CSV, "INVALID_UTF8");
    }
    @Test void csvExtraCellsAreRowErrorsAndNextRowSurvives() {
        ParsedFile f = text("catalogKey\nTGT-1,x\nTGT-2\n", FileFormat.CSV);
        code(f,"COLUMN_COUNT"); assertThat(f.getRows()).hasSize(2);
    }
    @Test void jsonKeepsMissingNullAndRejectsEmptyString() {
        ParsedFile f = text(json("[{\"catalogKey\":\"TGT-1\",\"comment\":null},{\"catalogKey\":\"TGT-2\",\"name\":\"\"}]"), FileFormat.JSON);
        assertThat(patch(f).has("name")).isFalse(); assertThat(patch(f).get("comment").isNull()).isTrue(); code(f,"EMPTY_STRING");
    }
    @Test void jsonChecksEnvelopeTypeVersionItemsAndTrailingTokens() {
        for (String s : Arrays.asList("{}", json("[]"), json("[{}]").replace("1.0", "2.0"), json("[{}]").replace("TARGET", "SATELLITE"), json("[{}]") + " {}", json("[{}]") + " garbage", "[{}]"))
            assertThatThrownBy(() -> text(s,FileFormat.JSON)).isInstanceOf(CatalogException.class);
    }
    @Test void jsonNullAndScalarItemsBecomeRowErrors() {
        ParsedFile f = text(json("[null,42,{\"catalogKey\":\"TGT-3\"}]"),FileFormat.JSON);
        assertThat(f.getRows()).hasSize(3); code(f,"INVALID_ROW"); assertThat(f.getRows().get(2).getRowNo()).isEqualTo(3);
    }
    @Test void jsonRejectsDuplicateKeysAndInvalidUtf8() {
        assertThatThrownBy(() -> text(json("[{\"catalogKey\":\"a\",\"catalogKey\":\"b\"}]"),FileFormat.JSON)).isInstanceOf(CatalogException.class);
        rejects(new byte[] {(byte)0xff}, FileFormat.JSON,"INVALID_UTF8");
    }
    @Test void unknownFieldsWarnAndRemainInRaw() {
        ParsedFile f = text(json("[{\"catalogKey\":\"TGT-1\",\"future\":5}]"),FileFormat.JSON);
        assertThat(f.getRows().get(0).getIssues()).anySatisfy(i -> {assertThat(i.getCode()).isEqualTo("UNKNOWN_FIELD"); assertThat(i.getLevel()).isEqualTo(Level.WARN);});
        assertThat(f.getRows().get(0).getRaw().has("future")).isTrue();
    }
    @Test void unitsRejectOldFieldsConflictsPrecisionAndCapacity() {
        for (String item : Arrays.asList("\"semiMajorAxisM\":7000", "\"semiMajorAxis\":7000", "\"semiMajorAxisKm\":7000,\"semiMajorAxisM\":7000000", "\"semiMajorAxisKm\":0.0000000001", "\"semiMajorAxisKm\":10000000000000")) {
            ParsedFile f = text(json("[{\"catalogKey\":\"TGT-1\","+item+"}]"),FileFormat.JSON);
            assertThat(f.getRows().get(0).getIssues()).anyMatch(i -> i.getLevel() == Level.ERROR);
        }
        code(text(json("[{\"catalogKey\":\"TGT-1\",\"semiMajorAxisKm\":1,\"semiMajorAxis\":1}]"),FileFormat.JSON),"UNIT_CONFLICT");
        assertThat(patch(text("catalogKey,semiMajorAxisKm\nTGT-1,0.001",FileFormat.CSV)).get("semiMajorAxisM").decimalValue()).isEqualByComparingTo("1.000000");
    }
    @Test void numbersRangesTypesAndDatesAreStrict() {
        for (String field : Arrays.asList("semiMajorAxisKm", "eccentricity", "inclinationDeg", "raanDeg", "weightKg")) {
            code(text("catalogKey,"+field+"\nTGT-1,NaN",FileFormat.CSV),"INVALID_NUMBER");
        }
        for (String pair : Arrays.asList("semiMajorAxisKm,-1", "eccentricity,1", "inclinationDeg,181", "raanDeg,360", "weightKg,-1", "longitudeDeg,181", "latitudeDeg,-91", "minElevationDeg,-1", "maxElevationDeg,91"))
            code(text("catalogKey,"+pair.replace(',', '\n').split("\n")[0]+"\nTGT-1,"+pair.substring(pair.indexOf(',')+1), FileFormat.CSV),"OUT_OF_RANGE");
        code(text("catalogKey,epochTime\nTGT-1,2026-01-01T00:00:00",FileFormat.CSV),"INVALID_TIME");
        code(text("catalogKey,launchDate\nTGT-1,2026-02-30",FileFormat.CSV),"INVALID_DATE");
        code(text(json("[{\"catalogKey\":\"TGT-1\",\"name\":42}]"),FileFormat.JSON),"INVALID_TYPE");
    }
    @Test void identifiersEnumsAndLengthsAreValidatedWithoutDatabaseGuesses() {
        assertThat(patch(text("noradCatId\n123", FileFormat.CSV)).get("catalogKey").asText()).isEqualTo("TGT-123");
        assertThat(patch(text("objectId\n2026-001A",FileFormat.CSV)).get("catalogKey").asText()).isEqualTo("TGT-2026-001A");
        code(text("name\nnameOnly",FileFormat.CSV),"CATALOG_KEY_REQUIRED");
        code(text("catalogKey\n../bad",FileFormat.CSV),"INVALID_KEY");
        code(text("catalogKey,noradCatId\nTGT-1,0",FileFormat.CSV),"INVALID_NORAD");
        code(text("catalogKey,modelType,action\nTGT-1,OTHER,DELETE",FileFormat.CSV),"INVALID_ENUM");
        code(text("catalogKey,name\nTGT-1,"+String.join("",Collections.nCopies(256,"x")),FileFormat.CSV),"TOO_LONG");
        ParsedFile f = parser.parse(new ByteArrayInputStream("catalogKey\nTGT-1".getBytes(StandardCharsets.UTF_8)), "t.csv",CatalogType.TARGET,FileFormat.CSV,ImportMode.UPDATE_ONLY,null);
        assertThat(f.getRows().get(0).getIssues()).isEmpty();
    }
    @Test void explicitInsertConflictsWithUpdateOnlyAndParametersAreValidated() {
        ParsedFile f = parser.parse(new ByteArrayInputStream("catalogKey,action\nTGT-1,INSERT".getBytes(StandardCharsets.UTF_8)),"a.csv",CatalogType.TARGET,FileFormat.CSV,ImportMode.UPDATE_ONLY,null);
        code(f,"MODE_CONFLICT");
        assertThatThrownBy(() -> parser.parse(new ByteArrayInputStream(new byte[0]),"a.csv",CatalogType.TARGET,FileFormat.CSV,null,null)).isInstanceOf(CatalogException.class);
        assertThatThrownBy(() -> parser.parse(new ByteArrayInputStream(new byte[0]),"a.csv",CatalogType.TARGET,FileFormat.CSV,ImportMode.UPSERT," ")).isInstanceOf(CatalogException.class);
    }
    @Test void clearingInapplicableModelFieldsIsAllowedButHalfTleIsRejected() {
        ParsedFile f = text(json("[{\"catalogKey\":\"TGT-1\",\"firstOrbit\":null,\"secondOrbit\":null,\"semiMajorAxisKm\":null}]"),FileFormat.JSON);
        assertThat(f.getRows().get(0).getIssues()).isEmpty(); assertThat(patch(f).get("semiMajorAxisM").isNull()).isTrue();
        code(text(json("[{\"catalogKey\":\"TGT-1\",\"firstOrbit\":\"x\"}]"),FileFormat.JSON),"TLE_PAIR_REQUIRED");
    }
    @Test void tleTwoLinesPreserveRawAndDoNotInventNameOrBelong() {
        ParsedFile f = parser.parse(new ByteArrayInputStream((L1+"\n"+L2).getBytes(StandardCharsets.UTF_8)),"a.tle",CatalogType.TARGET,FileFormat.TLE,ImportMode.UPDATE_ONLY,"CN");
        assertThat(f.getRows().get(0).getIssues()).isEmpty(); assertThat(patch(f).get("firstOrbit").asText()).isEqualTo(L1);
        assertThat(patch(f).get("secondOrbit").asText()).isEqualTo(L2);
        assertThat(patch(f).has("name")).isFalse(); assertThat(patch(f).has("belong")).isFalse();
        assertThat(patch(f).has("semiMajorAxisM")).isFalse(); assertThat(patch(f).get("modelType").asText()).isEqualTo("TLE_SGP4");
        assertThat(Instant.parse(patch(f).get("epochTime").asText()).toString()).startsWith("2026-08-10");
    }
    @Test void tleThreeLinesAndMultipleRecordsUsePhysicalStartRows() {
        ParsedFile f = text("YAOGAN\n"+L1+"\n"+L2+"\n\n"+L1+"\n"+L2,FileFormat.TLE);
        assertThat(patch(f).get("name").asText()).isEqualTo("YAOGAN"); assertThat(f.getRows().get(1).getRowNo()).isEqualTo(5);
    }
    @Test void tleBadChecksumMismatchIncompleteEpochAndMotionAreErrors() {
        code(text(L1.substring(0,68)+"0\n"+L2,FileFormat.TLE),"INVALID_TLE");
        code(text(L1+"\n"+checksum(L2.substring(0,2)+"54700"+L2.substring(7)),FileFormat.TLE),"INVALID_TLE");
        code(text(L1,FileFormat.TLE),"TLE_PAIR_REQUIRED");
        code(text(checksum(L1.substring(0,18)+"26366.00000000"+L1.substring(32))+"\n"+L2,FileFormat.TLE),"INVALID_TLE");
        code(text(L1+"\n"+checksum(L2.substring(0,52)+" 0.00000000"+L2.substring(63)),FileFormat.TLE),"INVALID_TLE");
        assertThat(text(checksum(L1.substring(0,18)+"24366.00000000"+L1.substring(32))+"\n"+L2,FileFormat.TLE).getRows().get(0).getIssues()).isEmpty();
    }
    private static String checksum(String line) { int sum=0; for(int i=0;i<68;i++){char c=line.charAt(i); if(c>='0'&&c<='9')sum+=c-'0'; else if(c=='-')sum++;} return line.substring(0,68)+(sum%10); }

    @Test void xlsxReadsFirstSheetDatesAndBlankCellsWithPhysicalRows() throws Exception {
        byte[] bytes;
        try(XSSFWorkbook book = new XSSFWorkbook()) {
            org.apache.poi.ss.usermodel.Sheet s = book.createSheet("first");
            String[] h={"catalogKey","epochTime","launchDate","comment"}; s.createRow(0);
            org.apache.poi.ss.usermodel.Row header=s.getRow(0); for(int i=0;i<h.length;i++)header.createCell(i).setCellValue(h[i]);
            org.apache.poi.ss.usermodel.Row row=s.createRow(3); row.createCell(0).setCellValue("TGT-1");
            CellStyle style=book.createCellStyle(); style.setDataFormat(book.getCreationHelper().createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
            for(int i=1;i<3;i++){row.createCell(i).setCellValue(java.time.LocalDateTime.of(2026,1,2,3,4,5));row.getCell(i).setCellStyle(style);}
            book.createSheet("ignored").createRow(0).createCell(0).setCellFormula("1+1"); bytes=bytes(book);
        }
        ParsedFile f=parse(bytes,FileFormat.EXCEL); assertThat(f.getRows().get(0).getRowNo()).isEqualTo(4);
        assertThat(patch(f).get("epochTime").asText()).isEqualTo("2026-01-02T03:04:05Z");
        assertThat(patch(f).get("launchDate").asText()).isEqualTo("2026-01-02"); assertThat(patch(f).get("comment").isNull()).isTrue();
    }
    @Test void xlsx1904DatesUseWorkbookEpochAndMergesWarn() throws Exception {
        try(XSSFWorkbook book=new XSSFWorkbook()) {
            book.getCTWorkbook().getWorkbookPr().setDate1904(true); org.apache.poi.ss.usermodel.Sheet s=book.createSheet();
            s.createRow(0).createCell(0).setCellValue("catalogKey");s.getRow(0).createCell(1).setCellValue("launchDate");
            s.createRow(1).createCell(0).setCellValue("TGT-1");s.getRow(1).createCell(1).setCellValue(1);
            CellStyle st=book.createCellStyle();st.setDataFormat(book.createDataFormat().getFormat("yyyy-mm-dd"));s.getRow(1).getCell(1).setCellStyle(st);
            s.addMergedRegion(new CellRangeAddress(3,3,0,1));
            ParsedFile f=parse(bytes(book),FileFormat.EXCEL);assertThat(patch(f).get("launchDate").asText()).isEqualTo("1904-01-02");
            assertThat(f.getIssues()).anyMatch(i -> i.getCode().equals("MERGED_CELLS")&&i.getLevel()==Level.WARN);
        }
    }
    @Test void xlsxFormulaIsRejectedAndCachedValueNeverUsed() throws Exception {
        try(XSSFWorkbook b=new XSSFWorkbook()) { org.apache.poi.ss.usermodel.Sheet s=b.createSheet();s.createRow(0).createCell(0).setCellValue("catalogKey");s.getRow(0).createCell(1).setCellValue("weightKg");s.createRow(1).createCell(0).setCellValue("TGT-1");s.getRow(1).createCell(1).setCellFormula("1+1");b.getCreationHelper().createFormulaEvaluator().evaluateAll();code(parse(bytes(b),FileFormat.EXCEL),"FORMULA_NOT_ALLOWED"); }
    }
    @Test void xlsxRejectsFakeZipMacrosAndXmlEntities() throws Exception {
        rejects("not a zip".getBytes(StandardCharsets.UTF_8),FileFormat.EXCEL,"INVALID_XLSX");
        byte[] normal=workbook();
        rejects(rewriteZip(normal,"xl/vbaProject.bin",new byte[]{1,2}),FileFormat.EXCEL,"MACRO_NOT_ALLOWED");
        rejects(rewriteZip(normal,"xl/worksheets/sheet1.xml","<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY xxe SYSTEM \"file:///nonexistent\">]><worksheet>&xxe;</worksheet>".getBytes(StandardCharsets.UTF_8)),FileFormat.EXCEL,"INVALID_XLSX");
    }
    @Test void xlsxExpandedEntryTotalAndCellLengthAreBounded() throws Exception {
        rejects(rewriteZip(workbook(),"xl/bomb.bin",new byte[32*1024*1024+1]),FileFormat.EXCEL,"ZIP_LIMIT");
        byte[] b=workbook();for(int i=0;i<3;i++)b=rewriteZip(b,"xl/bomb"+i+".bin",new byte[24*1024*1024]);rejects(b,FileFormat.EXCEL,"ZIP_LIMIT");
        byte[] sheet=("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>catalogKey</t></is></c></row><row r=\"2\"><c r=\"A2\" t=\"inlineStr\"><is><t>"+String.join("",Collections.nCopies(65537,"x"))+"</t></is></c></row></sheetData></worksheet>").getBytes(StandardCharsets.UTF_8);
        rejects(rewriteZip(workbook(),"xl/worksheets/sheet1.xml",sheet),FileFormat.EXCEL,"CELL_LIMIT");
    }
    @Test void recordLimitAccepts20000AndRejects20001() {
        StringBuilder b=new StringBuilder("catalogKey\n");for(int i=0;i<20000;i++)b.append("TGT-").append(i).append('\n');
        assertThat(text(b.toString(),FileFormat.CSV).getRows()).hasSize(20000);
        rejects(b.append("TGT-over\n").toString().getBytes(StandardCharsets.UTF_8),FileFormat.CSV,"ROW_LIMIT");
    }
    @Test void streamingLimitDoesNotTrustAvailableAndStopsAtBoundary() {
        final long[] read={0}; InputStream input=new InputStream(){public int read(){read[0]++;return '#';}public int available(){return 0;}};
        assertThatThrownBy(() -> parser.parse(input,"a.csv",CatalogType.TARGET,FileFormat.CSV,ImportMode.UPSERT,null)).isInstanceOf(CatalogException.class);
        assertThat(read[0]).isLessThanOrEqualTo(20L*1024*1024+1);
        // 合法短注释行跨越 20MiB，以实际字节计数而非单元格长度触发限额。
        InputStream repeated=new InputStream(){long n;public int read(){return n++%2==0?'#':'\n';}};
        assertThatThrownBy(() -> parser.parse(repeated,"a.csv",CatalogType.TARGET,FileFormat.CSV,ImportMode.UPSERT,null)).isInstanceOf(CatalogException.class).extracting(e -> ((CatalogException)e).getCode()).isEqualTo("FILE_LIMIT");
    }
    @Test void emptyAndUnsafeFileNamesAreRejected() {
        rejects(new byte[0],FileFormat.CSV,"EMPTY_FILE");
        for(String filename:Arrays.asList("../a.csv","x\\a.csv","a.json","..csv","a.csv/evil"))
            assertThatThrownBy(() -> parser.parse(new ByteArrayInputStream("catalogKey\nTGT-1".getBytes(StandardCharsets.UTF_8)),filename,CatalogType.TARGET,FileFormat.CSV,ImportMode.UPSERT,null)).isInstanceOf(CatalogException.class);
        assertThat(parser.parse(new ByteArrayInputStream("catalogKey\nTGT-1".getBytes(StandardCharsets.UTF_8)),"A.CSV",CatalogType.TARGET,FileFormat.CSV,ImportMode.UPSERT,null).getRows()).hasSize(1);
    }
    @Test void jsonEscapedNulEvenInUnknownNestedFieldsIsAnError() {
        rejects(json("[{\"catalogKey\":\"TGT-1\",\"future\":{\"nested\":\"\\u0000\"}}]").getBytes(StandardCharsets.UTF_8),FileFormat.JSON,"NUL_CHARACTER");
    }
    @Test void exactJsonDecimalPrecisionAndExplicitUnitClearArePreserved() {
        assertThat(patch(text(json("[{\"catalogKey\":\"TGT-1\",\"semiMajorAxisKm\":7000.123456789}]"),FileFormat.JSON)).get("semiMajorAxisM").decimalValue()).isEqualByComparingTo("7000123.456789");
        code(text(json("[{\"catalogKey\":\"TGT-1\",\"semiMajorAxisKm\":7000.1234567891}]"),FileFormat.JSON),"NUMBER_PRECISION");
    }
    @Test void satelliteAndStationKeyRulesDoNotInventStationKeys() {
        ParsedFile sat=parser.parse(new ByteArrayInputStream("noradCatId\n123".getBytes(StandardCharsets.UTF_8)),"s.csv",CatalogType.SATELLITE,FileFormat.CSV,ImportMode.UPSERT,null);
        assertThat(patch(sat).get("catalogKey").asText()).isEqualTo("SAT-123");
        ParsedFile station=parser.parse(new ByteArrayInputStream("noradCatId\n123".getBytes(StandardCharsets.UTF_8)),"s.csv",CatalogType.STATION,FileFormat.CSV,ImportMode.UPSERT,null);code(station,"CATALOG_KEY_REQUIRED");
    }
    @Test void allFourFormatsEnforceRecordLimits() throws Exception {
        StringBuilder items=new StringBuilder("[");for(int i=0;i<20001;i++){if(i>0)items.append(',');items.append("{\"catalogKey\":\"TGT-").append(i).append("\"}");}items.append(']');
        rejects(json(items.toString()).getBytes(StandardCharsets.UTF_8),FileFormat.JSON,"ROW_LIMIT");
        StringBuilder tle=new StringBuilder();for(int i=0;i<20001;i++)tle.append(L1).append('\n').append(L2).append('\n');rejects(tle.toString().getBytes(StandardCharsets.UTF_8),FileFormat.TLE,"ROW_LIMIT");
        // 使用真实工作簿；SAX对20001条数据触发限额，不把整个sheet加载为对象。
        try(XSSFWorkbook b=new XSSFWorkbook()){org.apache.poi.ss.usermodel.Sheet s=b.createSheet();s.createRow(0).createCell(0).setCellValue("catalogKey");for(int i=1;i<=20001;i++)s.createRow(i).createCell(0).setCellValue("TGT-"+i);rejects(bytes(b),FileFormat.EXCEL,"ROW_LIMIT");}
    }
    @Test void exactFileByteLimitIsAcceptedAndOneMoreByteIsRejected() {
        byte[] input=new byte[20*1024*1024];byte[] first="catalogKey\nTGT-1\n#".getBytes(StandardCharsets.UTF_8);System.arraycopy(first,0,input,0,first.length);Arrays.fill(input,first.length,input.length,(byte)'x');
        assertThat(parse(input,FileFormat.CSV).getBytesRead()).isEqualTo(input.length);
        rejects(Arrays.copyOf(input,input.length+1),FileFormat.CSV,"FILE_LIMIT");
    }
    @Test void structuredTleInfersOnlyMissingMetadataAndRejectsConflictingOrClearedMetadata() throws Exception {
        ObjectMapper mapper=new ObjectMapper();ObjectNode row=mapper.createObjectNode().put("catalogKey","TGT-1").put("firstOrbit",L1).put("secondOrbit",L2);
        String base=mapper.writeValueAsString(row);
        ParsedFile good=text(json("["+base+"]"),FileFormat.JSON);
        assertThat(good.getRows().get(0).getIssues()).isEmpty();assertThat(patch(good).get("modelType").asText()).isEqualTo("TLE_SGP4");
        String epoch=patch(good).get("epochTime").asText();
        row.put("modelType","KEPLER_6");ParsedFile conflict=text(json("["+mapper.writeValueAsString(row)+"]"),FileFormat.JSON);code(conflict,"MODEL_CONFLICT");assertThat(patch(conflict).get("modelType").asText()).isEqualTo("KEPLER_6");
        row.put("modelType","TLE_SGP4").put("epochTime","2026-01-01T00:00:00Z");code(text(json("["+mapper.writeValueAsString(row)+"]"),FileFormat.JSON),"TLE_EPOCH_CONFLICT");
        row.put("epochTime",epoch);assertThat(text(json("["+mapper.writeValueAsString(row)+"]"),FileFormat.JSON).getRows().get(0).getIssues()).isEmpty();
        row.putNull("modelType");row.putNull("epochTime");ParsedFile cleared=text(json("["+mapper.writeValueAsString(row)+"]"),FileFormat.JSON);code(cleared,"REQUIRED_FIELD_CLEARED");assertThat(patch(cleared).get("modelType").isNull()).isTrue();assertThat(patch(cleared).get("epochTime").isNull()).isTrue();
        ParsedFile kepler=text("catalogKey,modelType,firstOrbit,secondOrbit\nTGT-1,KEPLER_6,,",FileFormat.CSV);assertThat(kepler.getRows().get(0).getIssues()).isEmpty();
    }
    @Test void jsonDepthLimitAlsoCoversUnknownEnvelopeFields() {
        String nested="0";for(int i=0;i<128;i++)nested="{\"next\":"+nested+"}";
        String value=json("[{\"catalogKey\":\"TGT-1\"}]");value=value.substring(0,value.length()-1)+",\"future\":"+nested+"}";
        rejects(value.getBytes(StandardCharsets.UTF_8),FileFormat.JSON,"JSON_DEPTH_LIMIT");
        String item="{\"catalogKey\":\"TGT-1\",\"future\":"+nested+"}";rejects(json("["+item+"]").getBytes(StandardCharsets.UTF_8),FileFormat.JSON,"JSON_DEPTH_LIMIT");
    }
    @Test void jsonUnknownEnvelopeEscapedNulIsRejected() {
        String value=json("[{\"catalogKey\":\"TGT-1\"}]");
        rejects((value.substring(0,value.length()-1)+",\"future\":{\"value\":\"\\u0000\"}}").getBytes(StandardCharsets.UTF_8),FileFormat.JSON,"NUL_CHARACTER");
    }
    /** XML字符引用必须先解码；dummy普通类型不能掩盖真实workbook类型，VBA项目也不能靠改名绕过。 */
    @Test void xlsxDecodedContentTypesRejectEncodedMacrosAndBindRealWorkbookPart() throws Exception {
        byte[] normal=workbook();String original=new String(zipEntry(normal,"[Content_Types].xml"),StandardCharsets.UTF_8);
        String ordinary="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml";
        String dummy="<Override PartName=\"/dummy.xml\" ContentType=\""+ordinary+"\"/>";
        String encoded=original.replace(ordinary,"application/vnd.ms-excel.sheet.macro&#69;nabled.main+xml").replace("</Types>",dummy+"</Types>");
        rejects(rewriteZip(normal,"[Content_Types].xml",encoded.getBytes(StandardCharsets.UTF_8)),FileFormat.EXCEL,"MACRO_NOT_ALLOWED");
        String renamed=original.replace("</Types>","<Override PartName=\"/xl/hidden.dat\" ContentType=\"application/vnd.ms-office.vbaPro&#106;ect\"/></Types>");
        byte[] hidden=rewriteZip(normal,"xl/hidden.dat",new byte[]{1,2,3});
        rejects(rewriteZip(hidden,"[Content_Types].xml",renamed.getBytes(StandardCharsets.UTF_8)),FileFormat.EXCEL,"MACRO_NOT_ALLOWED");
        String wrongActual=original.replace(ordinary,"application/xml").replace("</Types>",dummy+"</Types>");
        byte[] withDummy=rewriteZip(normal,"dummy.xml","<dummy/>".getBytes(StandardCharsets.UTF_8));
        rejects(rewriteZip(withDummy,"[Content_Types].xml",wrongActual.getBytes(StandardCharsets.UTF_8)),FileFormat.EXCEL,"INVALID_XLSX");
    }
    /** 日期数据错误必须留在所属行，保留原序列文本，同时让后续真实日期行继续返回。 */
    @Test void xlsxBadDateSerialKeepsRowErrorAndFollowingValidRow() throws Exception {
        byte[] source;
        try(XSSFWorkbook b=new XSSFWorkbook()){
            org.apache.poi.ss.usermodel.Sheet s=b.createSheet();s.createRow(0).createCell(0).setCellValue("catalogKey");s.getRow(0).createCell(1).setCellValue("launchDate");
            CellStyle st=b.createCellStyle();st.setDataFormat(b.createDataFormat().getFormat("yyyy-mm-dd"));
            s.createRow(1).createCell(0).setCellValue("TGT-bad");s.getRow(1).createCell(1).setCellValue(-1);s.getRow(1).getCell(1).setCellStyle(st);
            s.createRow(2).createCell(0).setCellValue("TGT-good");s.getRow(2).createCell(1).setCellValue(java.time.LocalDateTime.of(2026,1,2,0,0));s.getRow(2).getCell(1).setCellStyle(st);source=bytes(b);
        }
        String sheet=new String(zipEntry(source,"xl/worksheets/sheet1.xml"),StandardCharsets.UTF_8);assertThat(sheet).contains("<v>-1.0</v>");
        for(String invalid:Arrays.asList("-1.0","NaN","Infinity","1e309","not-a-number")){
            byte[] input=rewriteZip(source,"xl/worksheets/sheet1.xml",sheet.replace("<v>-1.0</v>","<v>"+invalid+"</v>").getBytes(StandardCharsets.UTF_8));
            ParsedFile f=parse(input,FileFormat.EXCEL);assertThat(f.getRows()).hasSize(2);assertThat(f.getRows().get(0).getRowNo()).isEqualTo(2);
            assertThat(f.getRows().get(0).getRaw().get("launchDate").asText()).isEqualTo(invalid);
            assertThat(f.getRows().get(0).getIssues()).anySatisfy(i->{assertThat(i.getLevel()).isEqualTo(Level.ERROR);assertThat(i.getField()).isEqualTo("launchDate");assertThat(i.getCode()).isEqualTo("INVALID_DATE");});
            assertThat(f.getRows().get(1).getRowNo()).isEqualTo(3);assertThat(f.getRows().get(1).getIssues()).isEmpty();assertThat(f.getRows().get(1).getNormalized().get("launchDate").asText()).isEqualTo("2026-01-02");
        }
    }
    /** 中间缺第二行不能吞下后续两行或带名称的三行记录，恢复点沿用真实物理行号。 */
    @Test void tleMissingSecondLineResynchronizesAtNextTwoOrThreeLineRecord() {
        for(String next:Arrays.asList(L1+"\n"+L2,"NEXT-NAME\n"+L1+"\n"+L2)){
            ParsedFile f=text(L1+"\n"+next,FileFormat.TLE);assertThat(f.getRows()).hasSize(2);assertThat(f.getRows().get(0).getRowNo()).isEqualTo(1);
            assertThat(f.getRows().get(0).getIssues()).anyMatch(i->i.getCode().equals("TLE_PAIR_REQUIRED"));
            Row good=f.getRows().get(1);assertThat(good.getRowNo()).isEqualTo(2);assertThat(good.getIssues()).isEmpty();assertThat(good.getNormalized().get("catalogKey").asText()).isEqualTo("TGT-54699");
            if(next.startsWith("NEXT-NAME"))assertThat(good.getNormalized().get("name").asText()).isEqualTo("NEXT-NAME");else assertThat(good.getNormalized().has("name")).isFalse();
        }
    }
    private static byte[] zipEntry(byte[] source,String name)throws IOException {
        try(ZipInputStream in=new ZipInputStream(new ByteArrayInputStream(source))){ZipEntry e;byte[] buf=new byte[8192];while((e=in.getNextEntry())!=null){if(!e.getName().equals(name))continue;ByteArrayOutputStream out=new ByteArrayOutputStream();int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);return out.toByteArray();}}
        throw new IOException("测试ZIP缺少entry: "+name);
    }
    private static byte[] bytes(XSSFWorkbook b)throws IOException {ByteArrayOutputStream o=new ByteArrayOutputStream();b.write(o);return o.toByteArray();}
    private static byte[] workbook()throws IOException{try(XSSFWorkbook b=new XSSFWorkbook()){org.apache.poi.ss.usermodel.Sheet s=b.createSheet();s.createRow(0).createCell(0).setCellValue("catalogKey");s.createRow(1).createCell(0).setCellValue("TGT-1");return bytes(b);}}
    private static byte[] rewriteZip(byte[] source,String name,byte[] data)throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();try(ZipOutputStream z=new ZipOutputStream(out);ZipInputStream in=new ZipInputStream(new ByteArrayInputStream(source))){ZipEntry e;byte[] buf=new byte[8192];while((e=in.getNextEntry())!=null){if(e.getName().equals(name))continue;z.putNextEntry(new ZipEntry(e.getName()));int n;while((n=in.read(buf))!=-1)z.write(buf,0,n);z.closeEntry();}z.putNextEntry(new ZipEntry(name));z.write(data);z.closeEntry();}return out.toByteArray();
    }
}
