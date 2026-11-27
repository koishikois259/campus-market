package cn.campusmarket.demo.desktop;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** SQL function bridge used only by the embedded desktop demo database. */
public final class DesktopSqlFunctions {
    private DesktopSqlFunctions() {}

    public static Timestamp utcTimestamp(int precision) {
        return Timestamp.valueOf(LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC));
    }
}
