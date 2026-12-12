package org.telegram.messenger.telepremium.aicenter;

/** Stable Analyzer screen IDs. Keep these values compatible with shortcuts and deep links. */
public final class CenterRoutes {
    public static final int SOURCES = 0, SUMMARY = 1, ACTIVITY = 2, AUTHORS = 3, MEDIA = 4,
            TRANSCRIBER = 5, ANALYST = 6, REPORTS = 7, SETTINGS = 8, ACCOUNTS = 9;
    public static final String BRAND = "Polygon AI Analyzer";

    private CenterRoutes() {}

    public static int normalize(int screen) { return Math.max(SOURCES, Math.min(ACCOUNTS, screen)); }
    public static int[] primary() { return new int[]{SUMMARY, ANALYST, ACTIVITY, SOURCES}; }
    public static int[] tools() { return new int[]{MEDIA, TRANSCRIBER, REPORTS, ACCOUNTS, SETTINGS}; }
    public static int selectedTab(int screen) { return screen == AUTHORS ? ACTIVITY : screen; }
    public static boolean showsScope(int screen) { return screen == SUMMARY || screen == ANALYST
            || screen == ACTIVITY || screen == AUTHORS || screen == MEDIA || screen == TRANSCRIBER; }
}
