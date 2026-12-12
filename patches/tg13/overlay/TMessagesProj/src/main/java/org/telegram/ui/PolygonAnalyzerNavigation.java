package org.telegram.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.telepremium.aicenter.CenterRoutes;

/** Compact, always-visible navigation. Secondary screens use the same route dispatcher. */
final class PolygonAnalyzerNavigation extends LinearLayout {
    private final TelePremiumCenterUi ui;
    private final int[] routeIds = CenterRoutes.primary();
    private final ArrayList<LinearLayout> tabs = new ArrayList<>();
    private final IntFunction<Integer> icon;
    private final LinearLayout tools;

    PolygonAnalyzerNavigation(Context context, TelePremiumCenterUi ui,
            IntFunction<String> label, IntFunction<Integer> icon,
            IntConsumer open, String toolsLabel, Runnable openTools) {
        super(context);
        this.ui = ui;
        this.icon = icon;
        setOrientation(HORIZONTAL);
        setPadding(ui.dp(6), ui.dp(4), ui.dp(6), ui.dp(4));
        setBackgroundColor(ui.card());
        for (int id : routeIds) {
            tabs.add(addTab(label.apply(id), icon.apply(id), () -> open.accept(id)));
        }
        tools = addTab(toolsLabel, R.drawable.tp_aic_settings, openTools);
    }

    private LinearLayout addTab(String title, int icon, Runnable open) {
        LinearLayout tab = new LinearLayout(getContext());
        tab.setOrientation(VERTICAL);
        tab.setGravity(Gravity.CENTER);
        tab.setMinimumHeight(ui.dp(48));
        tab.setPadding(ui.dp(1), ui.dp(3), ui.dp(1), ui.dp(3));
        tab.setFocusable(true);
        tab.setContentDescription(title);
        ImageView glyph = ui.icon(icon, ui.sub(), 20);
        glyph.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        tab.addView(glyph);
        TextView caption = ui.text(title, 10, ui.sub(), false);
        caption.setGravity(Gravity.CENTER);
        caption.setSingleLine(true);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        caption.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        tab.addView(caption, new LayoutParams(-1, -2));
        tab.setOnClickListener(v -> open.run());
        addView(tab, new LayoutParams(0, -1, 1));
        return tab;
    }

    void select(int route) {
        int active = CenterRoutes.selectedTab(route);
        boolean matched = false;
        for (int i = 0; i < tabs.size(); i++) {
            boolean on = routeIds[i] == active;
            matched |= on;
            style(tabs.get(i), icon.apply(routeIds[i]), on);
        }
        style(tools, R.drawable.tp_aic_settings, !matched);
    }

    private void style(LinearLayout tab, int image, boolean on) {
        int color = on ? ui.accent() : ui.sub();
        ((ImageView) tab.getChildAt(0)).setImageDrawable(ui.drawable(image, color));
        TextView text = (TextView) tab.getChildAt(1);
        text.setTextColor(color);
        text.setTypeface(on ? AndroidUtilities.bold() : Typeface.DEFAULT);
        tab.setSelected(on);
        tab.setBackground(ui.ripple(ui.shape(on ? PolygonDesign.PINNED : ui.card(), 10, 0, 0), 10));
    }
}
