import java.time.Instant;
import java.util.TimeZone;
import org.telegram.messenger.telepremium.aicenter.CenterAgentIntent;
import static org.telegram.messenger.telepremium.aicenter.CenterAgentIntent.Period.*;

public final class CenterAgentIntentTest {
    private static int checks;
    public static void main(String[] args) {
        TimeZone msk = TimeZone.getTimeZone("Europe/Moscow");
        long now = millis("2026-12-13T10:15:00Z");
        checkWindow("Что было вчера?", msk, now, YESTERDAY, "2026-12-11T21:00:00Z", "2026-12-12T21:00:00Z");
        checkWindow("Что было сегодня?", msk, now, TODAY, "2026-12-12T21:00:00Z", "2026-12-13T10:15:00.001Z");
        checkWindow("за неделю", msk, now, LAST_7_DAYS, "2026-12-06T10:15:00Z", "2026-12-13T10:15:00.001Z");
        checkWindow("что было неделю назад", msk, now, DAY_A_WEEK_AGO, "2026-12-05T21:00:00Z", "2026-12-06T21:00:00Z");
        checkWindow("месяц назад", msk, now, DAY_A_MONTH_AGO, "2026-11-12T21:00:00Z", "2026-11-13T21:00:00Z");
        checkWindow("Статистика за месяц", msk, now, LAST_30_DAYS, "2026-11-13T10:15:00Z", "2026-12-13T10:15:00.001Z");
        checkWindow("за эту неделю подробно", msk, now, WEEK_TO_DATE, "2026-12-06T21:00:00Z", "2026-12-13T10:15:00.001Z");
        checkWindow("в этом месяце", msk, now, MONTH_TO_DATE, "2026-11-30T21:00:00Z", "2026-12-13T10:15:00.001Z");
        checkWindow("с 2026-12-04 по 2026-12-06", msk, now, CUSTOM, "2026-12-03T21:00:00Z", "2026-12-06T21:00:00Z");
        checkWindow("2026-12-12", msk, now, CUSTOM, "2026-12-11T21:00:00Z", "2026-12-12T21:00:00Z");
        checkWindow("2026-12-06 до 2026-12-04", msk, now, INVALID, "1970-01-01T00:00:00Z", "1970-01-01T00:00:00Z");
        checkWindow("2026-02-29", msk, now, INVALID, "1970-01-01T00:00:00Z", "1970-01-01T00:00:00Z");
        checkWindow("2026-12-01 по 2026-12-03 и 2026-12-04", msk, now, INVALID, "1970-01-01T00:00:00Z", "1970-01-01T00:00:00Z");
        TimeZone ny = TimeZone.getTimeZone("America/New_York");
        checkWindow("yesterday", ny, millis("2026-03-09T14:00:00Z"), YESTERDAY, "2026-03-08T05:00:00Z", "2026-03-09T04:00:00Z");
        checkWindow("yesterday", ny, millis("2026-11-02T14:00:00Z"), YESTERDAY, "2026-11-01T04:00:00Z", "2026-11-02T05:00:00Z");
        CenterAgentIntent i = CenterAgentIntent.parse("Кратко. Нет, лучше подробно расшифруй последнее видео", now, msk);
        check(i.transcribe && i.video && i.latestVideo && i.detailed && !i.explicitPeriod, "prompt flags");
        i = CenterAgentIntent.parse("Кратко, не расшифровывай видео, только статистика", now, msk);
        check(!i.transcribe && i.video && !i.latestVideo && !i.detailed && i.statistics, "negation and statistics");
        i = CenterAgentIntent.parse("Разбери приложенное видео", now, msk);
        check(i.video && !i.latestVideo && !i.transcribe, "don't replace selected video with latest");
        i = CenterAgentIntent.parse("EURUSD: сравни идеи закреплённого автора", now, msk);
        check(i.period == DEFAULT && !i.explicitPeriod && !i.statistics && !i.video, "analysis is not assumed to be statistics");
        System.out.println("CenterAgentIntentTest OK: " + checks + " checks, including 23h/25h local days");
    }

    private static void checkWindow(String q, TimeZone zone, long now, CenterAgentIntent.Period period, String start, String end) {
        CenterAgentIntent i = CenterAgentIntent.parse(q, now, zone);
        check(i.period == period && i.startMillis == millis(start) && i.endExclusiveMillis == millis(end),
                q + ": " + i.period + " " + Instant.ofEpochMilli(i.startMillis) + " to " + Instant.ofEpochMilli(i.endExclusiveMillis));
    }
    private static long millis(String iso) { return Instant.parse(iso).toEpochMilli(); }
    private static void check(boolean v, String label) { checks++; if (!v) throw new AssertionError(label); }
}
