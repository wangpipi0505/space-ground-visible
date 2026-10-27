import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.sql.*;
import java.time.*;
import java.util.Properties;
import java.util.TimeZone;

/** C09只读方言探针：凭据只从stdin读取，比较真实驱动的无时区历元及实际时刻处理。 */
public class JdbcClockProbe {
    private static void inspect(Connection c, String label) throws Exception {
        try (Statement s = c.createStatement();
                ResultSet r = s.executeQuery("SELECT @@session.time_zone,NOW(3),UTC_TIMESTAMP(3)")) {
            r.next();
            System.out.println(label + ".session=" + r.getString(1)
                    + ";nowText=" + r.getString(2) + ";utcText=" + r.getString(3)
                    + ";nowTimestampInstant=" + r.getTimestamp(2).toInstant());
        }
        Object[] values = {Timestamp.valueOf("2026-07-01 10:00:00.123"),
                LocalDateTime.parse("2026-07-01T10:00:00.123"),
                java.sql.Date.valueOf("2020-01-01")};
        String[] names = {"timestampEpoch", "localEpoch", "date"};
        for (int i=0;i<values.length;i++) {
            try (PreparedStatement p = c.prepareStatement("SELECT CAST(? AS "
                    + (i==2 ? "DATE" : "DATETIME(3)") + ")")) {
                p.setObject(1, values[i]);
                try (ResultSet r = p.executeQuery()) {
                    r.next();Object value=r.getObject(1);
                    System.out.println(label + "." + names[i] + ":dbText=" + r.getString(1)
                            + ";getObjectClass=" + value.getClass().getName() + ";getObject=" + value
                            + (i==2 ? "" : ";timestampLocal=" + r.getTimestamp(1).toLocalDateTime()
                                    + ";typedLocal=" + r.getObject(1,LocalDateTime.class)));
                }
            }
        }
    }
    public static void main(String[] args) throws Exception {
        BufferedReader in=new BufferedReader(new InputStreamReader(System.in,"UTF-8"));
        String url=in.readLine();Properties auth=new Properties();
        auth.setProperty("user",in.readLine());auth.setProperty("password",in.readLine());
        System.out.println("jvmTimezone="+TimeZone.getDefault().getID());
        try(Connection c=DriverManager.getConnection(url,auth)) {c.setReadOnly(true);inspect(c,"existing");}
        try(Connection c=DriverManager.getConnection(url+"&forceConnectionTimeZoneToSession=true",auth)) {
            c.setReadOnly(true);inspect(c,"utcSession");
        }
    }
}
