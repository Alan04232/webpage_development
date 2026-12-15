package ai.ahaboard.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Local settings persisted on-device via SharedPreferences.
 */
public final class AppSettings {

    private static final String PREFS = "ahaboard_settings";

    public static final String DEFAULT_BASE_URL = "https://openrouter.ai/api/v1";
    public static final String DEFAULT_MODEL = "openrouter/free";
    public static final String DEFAULT_LANGUAGE = "English";
    public static final String DEFAULT_THEME = "system";
    public static final String DEFAULT_FONT_SIZE = "medium";
    public static final float DEFAULT_TEMPERATURE = 0.4f;
    public static final String DEFAULT_UPDATE_URL =
            "https://raw.githubusercontent.com/Alan04232/webpage_development/main/update.json";

    public static final String[] LANGUAGES = {
            "English", "Chinese", "Spanish", "French", "German",
            "Italian", "Portuguese", "Japanese", "Korean", "Malay"
    };

    public static final String[] THEMES = {"system", "light", "dark"};
    public static final String[] FONT_SIZES = {"small", "medium", "large"};

    private final SharedPreferences prefs;
    public final boolean migrationFailed;

    public AppSettings(Context context) {
        this.prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String legacy = prefs.getString("api_key", "");
        if (prefs.contains("api_key")) setApiKey(legacy);
        migrationFailed = !legacy.isEmpty() && !hasApiKey();
    }

    public String getBaseUrl() {
        return prefs.getString("base_url", DEFAULT_BASE_URL);
    }

    public void setBaseUrl(String value) {
        prefs.edit().putString("base_url", cleanBaseUrl(value)).commit();
    }

    public String getApiKey() { return keyFor(getBaseUrl()); }

    public String keyFor(String address) {
        String encrypted = prefs.getString("credential", "");
        if (encrypted.isEmpty()) return "";
        try {
            return KeyVault.open(encrypted, address);
        } catch (Exception invalid) {
            return "";
        }
    }

    public void setApiKey(String value) {
        String key = value == null ? "" : value.trim();
        SharedPreferences.Editor editor = prefs.edit().remove("api_key").remove("credential");
        if (!key.isEmpty()) {
            try {
                editor.putString("credential", KeyVault.seal(key, getBaseUrl()));
            } catch (Exception unavailable) {
                // Never fall back to storing plaintext.
            }
        }
        editor.commit();
    }

    public String getModel() {
        String v = prefs.getString("model", DEFAULT_MODEL);
        return v == null || v.trim().isEmpty() ? DEFAULT_MODEL : v.trim();
    }

    public void setModel(String value) {
        String clean = value == null || value.trim().isEmpty() ? DEFAULT_MODEL : value.trim();
        prefs.edit().putString("model", clean).commit();
    }

    public String getLanguage() {
        return prefs.getString("language", DEFAULT_LANGUAGE);
    }

    public void setLanguage(String value) {
        prefs.edit().putString("language", value == null ? DEFAULT_LANGUAGE : value).apply();
    }

    public String getThemeMode() {
        return prefs.getString("theme_mode", DEFAULT_THEME);
    }

    public void setThemeMode(String value) {
        prefs.edit().putString("theme_mode", value == null ? DEFAULT_THEME : value).apply();
    }

    public String getFontSize() {
        return prefs.getString("font_size", DEFAULT_FONT_SIZE);
    }

    public void setFontSize(String value) {
        prefs.edit().putString("font_size", value == null ? DEFAULT_FONT_SIZE : value).apply();
    }

    public float getBoardTextSp() {
        String fs = getFontSize();
        if ("small".equals(fs)) return 13.5f;
        if ("large".equals(fs)) return 17.5f;
        return 15.5f;
    }

    public float getTemperature() {
        return prefs.getFloat("temperature", DEFAULT_TEMPERATURE);
    }

    public void setTemperature(float value) {
        float clamped = Math.max(0.0f, Math.min(1.5f, value));
        prefs.edit().putFloat("temperature", clamped).apply();
    }

    public String getCustomPrompt() {
        return prefs.getString("custom_prompt", "");
    }

    public void setCustomPrompt(String value) {
        prefs.edit().putString("custom_prompt", value == null ? "" : value.trim()).apply();
    }

    public boolean checkOnStartup() {
        return prefs.getBoolean("check_updates", true);
    }

    public void setCheckOnStartup(boolean enabled) {
        prefs.edit().putBoolean("check_updates", enabled).apply();
    }

    public boolean updateCheckDue() {
        long elapsed = System.currentTimeMillis() - prefs.getLong("last_check", 0);
        return checkOnStartup() && (elapsed < 0 || elapsed >= 86400000L);
    }

    public void markUpdateChecked() {
        prefs.edit().putLong("last_check", System.currentTimeMillis()).apply();
    }

    public String getUpdateUrl() {
        String v = prefs.getString("update_url", DEFAULT_UPDATE_URL);
        if (v == null || v.trim().isEmpty() || v.contains("/releases/update.json")) {
            return DEFAULT_UPDATE_URL;
        }
        return v.trim();
    }

    public void setUpdateUrl(String value) {
        prefs.edit().putString("update_url", value == null ? "" : value.trim()).apply();
    }

    public boolean isWebResearchEnabled() {
        return prefs.getBoolean("web_research", false);
    }

    public void setWebResearchEnabled(boolean enabled) {
        prefs.edit().putBoolean("web_research", enabled).apply();
    }

    public boolean isAutoSpeakEnabled() {
        return prefs.getBoolean("auto_speak", true);
    }

    public void setAutoSpeakEnabled(boolean enabled) {
        prefs.edit().putBoolean("auto_speak", enabled).apply();
    }

    public boolean hasApiKey() {
        return !getApiKey().isEmpty();
    }

    public void resetDefaults() {
        prefs.edit()
                .putString("base_url", DEFAULT_BASE_URL)
                .remove("api_key").remove("credential")
                .putString("model", DEFAULT_MODEL)
                .putString("language", DEFAULT_LANGUAGE)
                .putString("theme_mode", DEFAULT_THEME)
                .putString("font_size", DEFAULT_FONT_SIZE)
                .putFloat("temperature", DEFAULT_TEMPERATURE)
                .putString("custom_prompt", "")
                .putBoolean("check_updates", true)
                .remove("last_check")
                .putBoolean("web_research", false)
                .putBoolean("auto_speak", true)
                .putString("update_url", DEFAULT_UPDATE_URL)
                .apply();
    }

    public static String cleanBaseUrl(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            return DEFAULT_BASE_URL;
        }
        if (!value.contains("://")) {
            value = "https://" + value;
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }
}
