package com.example.pocketpythonide;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Scrollable, keyboard-accessible groups of actions in the active workbench theme. */
final class WorkbenchSheet {
    private final Context context;
    private final int text, muted, accent, border;
    private final LinearLayout body;
    private final String title;
    private AlertDialog dialog;

    WorkbenchSheet(Activity host, String title, boolean light, int text, int muted, int accent, int border) {
        context = new ContextThemeWrapper(host, light ? android.R.style.Theme_Material_Light_Dialog_Alert
                : android.R.style.Theme_Material_Dialog_Alert);
        this.text = text;
        this.muted = muted;
        this.accent = accent;
        this.border = border;
        this.title = title;
        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(4), dp(20), dp(8));
    }

    private int dp(int n) { return Math.round(n * context.getResources().getDisplayMetrics().density); }

    private TextView label(String value, int size, int color, boolean bold) {
        TextView v = new TextView(context);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return v;
    }

    void section(String name) {
        if (body.getChildCount() > 0) {
            View line = new View(context);
            line.setBackgroundColor(border);
            body.addView(line, -1, Math.max(1, dp(1)));
        }
        TextView v = label(name, 13, muted, true);
        v.setPadding(dp(4), dp(14), dp(4), dp(4));
        body.addView(v);
    }

    void note(String value) {
        TextView v = label(value, 14, text, false);
        v.setPadding(dp(4), dp(6), dp(4), dp(12));
        v.setTextIsSelectable(true);
        body.addView(v);
    }

    void action(String name, String hint, boolean enabled, Runnable task) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(4), dp(8), dp(4), dp(8));
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(label(name, 16, text, false));
        if (!hint.isEmpty()) labels.addView(label(hint, 13, muted, false));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        TextView next = label("›", 21, muted, false);
        next.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(next);
        android.util.TypedValue ripple = new android.util.TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        if (ripple.resourceId != 0) row.setBackgroundResource(ripple.resourceId);
        bind(row, enabled, task);
    }

    void primary(String name, Runnable task) {
        TextView button = label(name, 16, android.graphics.Color.WHITE, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(50));
        button.setPadding(dp(12),dp(8),dp(12),dp(8));
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(10));
        shape.setColor(accent);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x44ffffff), shape, null));
        bind(button, true, task);
    }

    private void bind(View v, boolean enabled, Runnable task) {
        v.setOnClickListener(view -> {
            dialog.dismiss();
            task.run();
        });
        v.setEnabled(enabled);
        v.setFocusable(enabled);
        if (!enabled) v.setAlpha(.55f);
        body.addView(v, -1, -2);
    }

    void show() {
        ScrollView scroll = new ScrollView(context);
        scroll.addView(body);
        if (context.getResources().getConfiguration().screenHeightDp < 460) {
            LinearLayout panel = new LinearLayout(context);
            panel.setOrientation(LinearLayout.VERTICAL);
            LinearLayout heading = new LinearLayout(context);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.setPadding(dp(24),0,dp(12),0);
            TextView caption = label(title,17,text,true);
            caption.setSingleLine(true);
            caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
            heading.addView(caption,new LinearLayout.LayoutParams(0,-2,1));
            TextView close = label("关闭",15,text,false);
            close.setGravity(Gravity.CENTER);
            close.setPadding(dp(12),0,dp(12),0);
            close.setMinHeight(dp(48));
            close.setOnClickListener(v -> dialog.dismiss());
            heading.addView(close);
            panel.addView(heading,-1,-2);
            panel.addView(scroll,-1,-1);
            dialog = new AlertDialog.Builder(context).setView(panel).show();
            dialog.getWindow().setLayout(-1,-1);
            return;
        }
        dialog = new AlertDialog.Builder(context).setTitle(title).setView(scroll)
                .setNegativeButton("关闭",null).show();
    }
}
