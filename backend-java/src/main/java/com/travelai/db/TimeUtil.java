package com.travelai.db;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;

public final class TimeUtil {
    private static final DateTimeFormatter DB_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS");
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("yyyy/MM/dd"),
            DateTimeFormatter.ofPattern("yyyy.MM.dd")
    );

    private TimeUtil() {
    }

    public static String nowDb() {
        return LocalDateTime.now(ZoneOffset.UTC).format(DB_TIME);
    }

    public static String iso(String dbTime) {
        if (dbTime == null || dbTime.isBlank()) {
            return null;
        }
        return dbTime.trim().replace(' ', 'T');
    }

    public static LocalDate toDate(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate date) {
            return date;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() > 10) {
            text = text.substring(0, 10);
        }
        for (DateTimeFormatter formatter : DATE_FORMATS) {
            try {
                return LocalDate.parse(text, formatter);
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }

    public static String date(Object value) {
        LocalDate date = toDate(value);
        return date == null ? null : date.toString();
    }

    public static int toInt(Object value, int fallback) {
        if (value == null || String.valueOf(value).isBlank()) {
            return fallback;
        }
        try {
            String text = String.valueOf(value).replace(",", "").replace("元", "").trim();
            return (int) Double.parseDouble(text);
        } catch (Exception ignored) {
            return fallback;
        }
    }
}
