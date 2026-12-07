package ai.ahaboard.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.view.View;
import android.view.Window;

/**
 * Light and Dark color palettes for AhaBoard.
 */
public final class ThemePalette {

    public final boolean isDark;
    public final int bg;
    public final int surface;
    public final int surfaceAlt;
    public final int topBar;
    public final int topBarText;
    public final int text;
    public final int textMuted;
    public final int border;
    public final int accent;
    public final int accentText;
    public final int chipBg;
    public final int error;
    public final int success;

    private ThemePalette(
            boolean isDark,
            int bg,
            int surface,
            int surfaceAlt,
            int topBar,
            int topBarText,
            int text,
            int textMuted,
            int border,
            int accent,
            int accentText,
            int chipBg,
            int error,
            int success) {
        this.isDark = isDark;
        this.bg = bg;
        this.surface = surface;
        this.surfaceAlt = surfaceAlt;
        this.topBar = topBar;
        this.topBarText = topBarText;
        this.text = text;
        this.textMuted = textMuted;
        this.border = border;
        this.accent = accent;
        this.accentText = accentText;
        this.chipBg = chipBg;
        this.error = error;
        this.success = success;
    }

    public static final ThemePalette LIGHT = new ThemePalette(
            false,
            0xFFFFFCF4, // warm cream background
            0xFFFFFFFF, // card surface
            0xFFF5F0E1, // subtle alt surface
            0xFF1F2A44, // navy top bar
            0xFFFFFCF4, // cream text on top bar
            0xFF1F2A44, // navy primary text
            0xFF5A647A, // muted slate text
            0xFFD8D0BE, // warm border
            0xFFFFD24D, // signature yellow accent
            0xFF1F2A44, // navy text on yellow
            0xFFF2EBDC, // chip background
            0xFFB3261E, // error red
            0xFF1B7A43  // success green
    );

    public static final ThemePalette DARK = new ThemePalette(
            true,
            0xFF0E1420, // deep slate-navy background
            0xFF172033, // elevated card surface
            0xFF1F2A42, // subtle alt surface
            0xFF121A2B, // dark top bar
            0xFFF4F1EA, // warm off-white text on top bar
            0xFFF4F1EA, // primary light text
            0xFFA3AEC4, // muted cool-gray text
            0xFF2D3B59, // slate border
            0xFFFFD24D, // signature yellow accent
            0xFF1F2A44, // navy text on yellow
            0xFF222E47, // chip background
            0xFFF28B82, // soft error red
            0xFF6DD58C  // soft success green
    );

    public static ThemePalette resolve(Context context, String themeMode) {
        if ("dark".equals(themeMode)) {
            return DARK;
        }
        if ("light".equals(themeMode)) {
            return LIGHT;
        }
        int nightFlags = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return nightFlags == Configuration.UI_MODE_NIGHT_YES ? DARK : LIGHT;
    }

    @SuppressWarnings("deprecation")
    public void applyToWindow(Activity activity) {
        Window window = activity.getWindow();
        window.setStatusBarColor(topBar);
        window.setNavigationBarColor(bg);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility();
            if (isDark) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
    }
}
