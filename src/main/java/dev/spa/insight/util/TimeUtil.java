package dev.spa.insight.util;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.util.regex.Pattern;

/**
 * 週と日の区切りを一箇所に閉じ込める。区切りはJSTの月曜0時（ISO週）で固定する。
 */
public final class TimeUtil {

    public static final ZoneId ZONE = ZoneId.of("Asia/Tokyo");

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final Pattern WEEK_KEY = Pattern.compile("\\d{4}-W\\d{2}");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    private TimeUtil() {
    }

    public static ZonedDateTime at(long epochMillis) {
        return Instant.ofEpochMilli(epochMillis).atZone(ZONE);
    }

    public static String weekKey(long epochMillis) {
        return weekKey(at(epochMillis).toLocalDate());
    }

    public static String weekKey(LocalDate date) {
        int year = date.get(IsoFields.WEEK_BASED_YEAR);
        int week = date.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
        return String.format("%04d-W%02d", year, week);
    }

    public static LocalDate weekStartDate(String weekKey) {
        int year = Integer.parseInt(weekKey.substring(0, 4));
        int week = Integer.parseInt(weekKey.substring(6));
        return LocalDate.of(year, 1, 4)
                .with(IsoFields.WEEK_BASED_YEAR, year)
                .with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, week)
                .with(DayOfWeek.MONDAY);
    }

    /**
     * 実在する ISO 週のキー（YYYY-Www）か。年は1以上、週は1〜53で、
     * 52週しかない年の W53 のように日付が繰り上がるものは除く。
     */
    public static boolean isValidWeekKey(String weekKey) {
        if (weekKey == null || !WEEK_KEY.matcher(weekKey).matches()) {
            return false;
        }
        int year = Integer.parseInt(weekKey.substring(0, 4));
        int week = Integer.parseInt(weekKey.substring(6));
        if (year < 1 || week < 1 || week > 53) {
            return false;
        }
        try {
            return weekKey(weekStartDate(weekKey)).equals(weekKey);
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static long weekStartMillis(String weekKey) {
        return weekStartDate(weekKey).atStartOfDay(ZONE).toInstant().toEpochMilli();
    }

    public static long weekEndMillis(String weekKey) {
        return weekStartDate(weekKey).plusWeeks(1).atStartOfDay(ZONE).toInstant().toEpochMilli();
    }

    public static String previousWeekKey(long epochMillis) {
        return weekKey(at(epochMillis).toLocalDate().minusWeeks(1));
    }

    public static String dayKey(long epochMillis) {
        return at(epochMillis).toLocalDate().format(DAY);
    }

    public static String dayKey(LocalDate date) {
        return date.format(DAY);
    }

    public static LocalDate parseDay(String dayKey) {
        return LocalDate.parse(dayKey, DAY);
    }

    public static long daysBetween(String fromDayKey, String toDayKey) {
        return ChronoUnit.DAYS.between(parseDay(fromDayKey), parseDay(toDayKey));
    }

    public static String stamp(long epochMillis) {
        return at(epochMillis).format(STAMP);
    }
}
