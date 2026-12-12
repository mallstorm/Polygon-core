package org.telegram.messenger.telepremium.aicenter;

import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolves only report parameters. It never picks an account, chat or author. */
public final class CenterAgentIntent {
    public enum Period {
        DEFAULT, TODAY, YESTERDAY, WEEK_TO_DATE, MONTH_TO_DATE, LAST_7_DAYS, LAST_30_DAYS,
        DAY_A_WEEK_AGO, DAY_A_MONTH_AGO, CUSTOM, INVALID
    }

    private static final String B = "(?<![\\p{L}\\p{N}])";
    private static final String E = "(?![\\p{L}\\p{N}])";
    private static final Pattern DATE = Pattern.compile(B + "(\\d{4})-(\\d{2})-(\\d{2})" + E);
    private static final Pattern RANGE = Pattern.compile("\\s*(?:to|through|по|до|[-–—])\\s*");
    private static final Pattern TODAY = words("сегодня|today");
    private static final Pattern YESTERDAY = words("вчера|вчерашн\\p{L}*|за\\s+вчера|(?:один\\s+)?день\\s+назад|yesterday|(?:a|one|1)\\s+day\\s+ago");
    private static final Pattern WEEK_AGO = words("недел[юя]\\s+назад|(?:a|one|1)\\s+week\\s+ago");
    private static final Pattern MONTH_AGO = words("месяц\\s+назад|(?:a|one|1)\\s+month\\s+ago");
    private static final Pattern WEEK_NOW = words("на\\s+этой\\s+неделе|за\\s+эту\\s+неделю|с\\s+начала\\s+недели|this\\s+week|week\\s+to\\s+date");
    private static final Pattern MONTH_NOW = words("в\\s+этом\\s+месяце|за\\s+этот\\s+месяц|с\\s+начала\\s+месяца|this\\s+month|month\\s+to\\s+date");
    private static final Pattern WEEK = words("недел[юяие]|7\\s+дн\\p{L}*|семь\\s+дней|(?:a|one|last|past)\\s+week|(?:last\\s+|past\\s+)?7\\s+days");
    private static final Pattern MONTH = words("месяц\\p{L}*|30\\s+дн\\p{L}*|тридцать\\s+дней|(?:a|one|last|past)\\s+month|(?:last\\s+|past\\s+)?30\\s+days");
    private static final Pattern VIDEO = words("видео\\p{L}*|ролик\\p{L}*|запис[ьи]\\p{L}*|videos?|recording|clip");
    private static final Pattern LATEST = words("последн\\p{L}*|свеж\\p{L}*|нов(?:ое|ый|ейшее)|latest|newest|most\\s+recent");
    private static final Pattern TRANSCRIBE = words("расшифр\\p{L}*|транскри\\p{L}*|transcri\\p{L}*");
    private static final Pattern STATS = words("статистик\\p{L}*|активност\\p{L}*|метрик\\p{L}*|сколько\\s+(?:сообщений|авторов|ответов)|statistic\\p{L}*|stats|activity|metrics");
    private static final Pattern DETAIL = words("подробн\\p{L}*|детальн\\p{L}*|развернут\\p{L}*|detailed|in\\s+detail|in.depth");
    private static final Pattern BRIEF = words("кратк\\p{L}*|коротко|вкратце|brief(?:ly)?|concise");
    private static final Pattern DENY_TRANSCRIBE = words("не\\s+(?:нужно\\s+)?(?:расшифр\\p{L}*|транскри\\p{L}*)|(?:don't|do\\s+not|no)\\s+transcri\\p{L}*");

    public final long startMillis, endExclusiveMillis;
    public final boolean detailed, transcribe, latestVideo, video, statistics, explicitPeriod;
    public final Period period;

    private CenterAgentIntent(Period period, long start, long end, boolean detailed,
            boolean transcribe, boolean video, boolean latestVideo, boolean statistics) {
        this.period = period;
        startMillis = start;
        endExclusiveMillis = end;
        this.detailed = detailed;
        this.transcribe = transcribe;
        this.video = video;
        this.latestVideo = latestVideo;
        this.statistics = statistics;
        explicitPeriod = period != Period.DEFAULT;
    }

    /** Local calendar boundaries, half-open [start, end). No floating UTC-day math. */
    public static CenterAgentIntent parse(String query, long nowMillis, TimeZone zone) {
        String q = (query == null ? "" : query).toLowerCase(Locale.ROOT).replace('ё', 'е');
        TimeZone tz = zone == null ? TimeZone.getDefault() : zone;
        Calendar start = new GregorianCalendar(tz);
        start.setTimeInMillis(nowMillis);
        long end = nowMillis == Long.MAX_VALUE ? nowMillis : nowMillis + 1;
        Period period = Period.DEFAULT;
        Matcher dates = DATE.matcher(q);
        if (dates.find()) {
            int afterFirst = dates.end();
            try {
                start = date(dates, tz);
                Calendar last = (Calendar) start.clone();
                if (dates.find()) {
                    if (!RANGE.matcher(q.substring(afterFirst, dates.start())).matches() ||
                            !lastDate(dates, q)) throw new IllegalArgumentException("Expected one date or a date range");
                    last = date(dates, tz);
                }
                if (last.before(start)) throw new IllegalArgumentException("Reversed date range");
                last.add(Calendar.DATE, 1);
                end = last.getTimeInMillis();
                period = Period.CUSTOM;
            } catch (IllegalArgumentException invalid) {
                start.setTimeInMillis(0);
                end = 0;
                period = Period.INVALID;
            }
        } else if (YESTERDAY.matcher(q).find() || WEEK_AGO.matcher(q).find() || MONTH_AGO.matcher(q).find()) {
            boolean weekAgo = WEEK_AGO.matcher(q).find(), monthAgo = MONTH_AGO.matcher(q).find();
            period = weekAgo ? Period.DAY_A_WEEK_AGO : monthAgo ? Period.DAY_A_MONTH_AGO : Period.YESTERDAY;
            if (monthAgo && !weekAgo) start.add(Calendar.MONTH, -1);
            else start.add(Calendar.DATE, weekAgo ? -7 : -1);
            midnight(start);
            Calendar next = (Calendar) start.clone();
            next.add(Calendar.DATE, 1);
            end = next.getTimeInMillis();
        } else if (WEEK_NOW.matcher(q).find()) {
            period = Period.WEEK_TO_DATE;
            midnight(start);
            start.add(Calendar.DATE, -((start.get(Calendar.DAY_OF_WEEK) + 5) % 7));
        } else if (MONTH_NOW.matcher(q).find()) {
            period = Period.MONTH_TO_DATE;
            start.set(Calendar.DAY_OF_MONTH, 1);
            midnight(start);
        } else if (WEEK.matcher(q).find() || MONTH.matcher(q).find()) {
            boolean month = MONTH.matcher(q).find();
            period = month ? Period.LAST_30_DAYS : Period.LAST_7_DAYS;
            start.add(Calendar.DATE, month ? -30 : -7);
        } else if (TODAY.matcher(q).find()) {
            period = Period.TODAY;
            midnight(start);
        } else {
            start.add(Calendar.DATE, -7);
        }
        boolean video = VIDEO.matcher(q).find(), transcribe = TRANSCRIBE.matcher(q).find() && !DENY_TRANSCRIBE.matcher(q).find();
        return new CenterAgentIntent(period, start.getTimeInMillis(), end,
                last(DETAIL, q) > last(BRIEF, q), transcribe, video, video && LATEST.matcher(q).find(), STATS.matcher(q).find());
    }

    private static boolean lastDate(Matcher match, String query) {
        return !DATE.matcher(query).region(match.end(), query.length()).find();
    }

    private static Calendar date(Matcher match, TimeZone zone) {
        Calendar result = new GregorianCalendar(zone);
        result.clear();
        result.setLenient(false);
        result.set(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)) - 1,
                Integer.parseInt(match.group(3)));
        result.getTimeInMillis(); // validate, e.g. 2026-02-29 or month 13
        return result;
    }

    private static void midnight(Calendar time) {
        time.set(Calendar.HOUR_OF_DAY, 0);
        time.set(Calendar.MINUTE, 0);
        time.set(Calendar.SECOND, 0);
        time.set(Calendar.MILLISECOND, 0);
    }

    private static int last(Pattern pattern, String q) {
        int pos = -1;
        Matcher matcher = pattern.matcher(q);
        while (matcher.find()) pos = matcher.start();
        return pos;
    }

    private static Pattern words(String pattern) {
        return Pattern.compile(B + "(?:" + pattern + ")" + E);
    }
}
