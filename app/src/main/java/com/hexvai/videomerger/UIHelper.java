package com.hexvai.videomerger;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** Colors, view factories and formatting helpers. Everything is built in code (no XML). */
public final class UIHelper {

    public static final int BG = 0xFF0D0E12;
    public static final int CARD = 0xFF1A1C23;
    public static final int OUTLINE = 0xFF2A2D38;
    public static final int ACCENT = 0xFF8B5CF6;
    public static final int TEXT = 0xFFF2F2F5;
    public static final int TEXT_DIM = 0xFF9A9CA8;
    public static final int SUCCESS = 0xFF4ADE80;
    public static final int ERROR = 0xFFF87171;

    private UIHelper() {}

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable rounded(Context c, int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(rounded(c, CARD, 16));
        int p = dp(c, 16);
        l.setPadding(p, p, p, p);
        return l;
    }

    public static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** Filled purple (primary) or outlined/dark (secondary) button. */
    public static Button button(Context c, String label, boolean primary) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(primary ? 0xFFFFFFFF : TEXT);
        b.setTypeface(primary ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        b.setStateListAnimator(null);
        b.setMinHeight(0);
        b.setMinimumHeight(dp(c, 48));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setGravity(Gravity.CENTER);
        int h = dp(c, 16);
        b.setPadding(h, 0, h, 0);

        GradientDrawable base = rounded(c, primary ? ACCENT : 0xFF252833, 14);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), base, null));
        return b;
    }

    public static void setEnabledLook(View v, boolean enabled) {
        v.setEnabled(enabled);
        v.setAlpha(enabled ? 1f : 0.4f);
    }

    public static LinearLayout.LayoutParams matchWrap(Context c, int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, topMarginDp);
        return lp;
    }

    // ------------------------------------------------------------------ formatting

    public static String formatDuration(long ms) {
        long total = Math.max(0, ms / 1000);
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        return h > 0
                ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.US, "%02d:%02d", m, s);
    }

    public static String formatSize(long bytes) {
        if (bytes < 0) return "unknown size";
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb);
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    public static String formatFps(float fps) {
        if (fps <= 0) return "? fps";
        return Math.abs(fps - Math.round(fps)) < 0.05f
                ? Math.round(fps) + " fps"
                : String.format(Locale.US, "%.2f fps", fps);
    }

    public static String formatBitrate(int bps) {
        if (bps <= 0) return "? Mbps";
        return String.format(Locale.US, "%.1f Mbps", bps / 1_000_000.0);
    }
}
