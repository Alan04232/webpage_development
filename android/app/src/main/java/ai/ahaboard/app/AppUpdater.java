package ai.ahaboard.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Checks a JSON update manifest and downloads/launches an APK update.
 * Expected JSON format:
 * {
 *   "versionCode": 2,
 *   "versionName": "1.1.0",
 *   "apkUrl": "https://example.com/ahaboard.apk",
 *   "notes": "What's new..."
 * }
 */
public final class AppUpdater {

    public static final class UpdateResult {
        public final boolean hasUpdate;
        public final int remoteCode;
        public final String remoteName;
        public final String apkUrl;
        public final String notes;
        public final String error;

        public UpdateResult(boolean hasUpdate, int remoteCode, String remoteName,
                            String apkUrl, String notes, String error) {
            this.hasUpdate = hasUpdate;
            this.remoteCode = remoteCode;
            this.remoteName = remoteName;
            this.apkUrl = apkUrl;
            this.notes = notes;
            this.error = error;
        }
    }

    public interface DownloadCallback {
        void onProgress(int percent);
        void onReady(Intent installIntent);
        void onError(String message);
    }

    @SuppressWarnings("deprecation")
    public static int getCurrentVersionCode(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) info.getLongVersionCode();
            }
            return info.versionCode;
        } catch (Exception e) {
            return 1;
        }
    }

    public static String getCurrentVersionName(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName != null ? info.versionName : "1.0.0";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    public static UpdateResult checkForUpdate(Context context, String manifestUrl) {
        String urlText = manifestUrl == null ? "" : manifestUrl.trim();
        if (urlText.isEmpty()) {
            return new UpdateResult(false, 0, "", "", "",
                    "Enter an Update Manifest JSON URL first.");
        }
        if (!urlText.startsWith("https://")) {
            return new UpdateResult(false, 0, "", "", "",
                    "Security Error: Update Manifest URL must use https://.");
        }
        HttpURLConnection conn = null;
        try {
            // Bust GitHub raw CDN cache so newly pushed update.json is seen immediately
            String sep = urlText.contains("?") ? "&" : "?";
            URL url = new URL(urlText + sep + "t=" + System.currentTimeMillis());
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", "AhaBoard-Android/1.1");
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            if (code == 404) {
                return new UpdateResult(false, 0, "", "", "",
                        "HTTP 404: Manifest not found. If using GitHub, ensure update.json exists and the repo is Public (or use a public/local URL).");
            }
            if (code < 200 || code >= 300) {
                return new UpdateResult(false, 0, "", "", "", "Server returned HTTP " + code);
            }

            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                char[] block = new char[2048];
                int n;
                while ((n=br.read(block))!=-1) {
                    if (sb.length()+n>32768) throw new java.io.IOException("Update manifest too large.");
                    sb.append(block,0,n);
                }
            }

            JSONObject json = new JSONObject(sb.toString());
            int remoteCode = json.optInt("versionCode", 0);
            String remoteName = json.optString("versionName", String.valueOf(remoteCode));
            String apkUrl = json.optString("apkUrl", "").trim();
            String notes = json.optString("notes", "").trim();

            if (remoteCode <= 0 || !apkUrl.startsWith("https://")) {
                return new UpdateResult(false, 0, "", "", "",
                        "Invalid manifest JSON (requires versionCode and an HTTPS apkUrl).");
            }

            int currentCode = getCurrentVersionCode(context);
            boolean hasUpdate = remoteCode > currentCode;
            return new UpdateResult(hasUpdate, remoteCode, remoteName, apkUrl, notes, null);
        } catch (Exception e) {
            return new UpdateResult(false, 0, "", "", "",
                    e.getMessage() != null ? e.getMessage() : "Update check failed");
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static void verifyUpdate(Context context, File file, int expectedCode) throws Exception {
        android.content.pm.PackageManager pm = context.getPackageManager();
        int flags = android.content.pm.PackageManager.GET_SIGNATURES;
        PackageInfo candidate = pm.getPackageArchiveInfo(file.getPath(), flags);
        PackageInfo installed = pm.getPackageInfo(context.getPackageName(), flags);
        if (candidate == null || !installed.packageName.equals(candidate.packageName)
                || candidate.versionCode != expectedCode || expectedCode <= installed.versionCode) {
            throw new java.io.IOException("This APK does not match the advertised app and version.");
        }
        if (candidate.signatures == null || candidate.signatures.length == 0
                || !java.util.Arrays.equals(candidate.signatures, installed.signatures)) {
            throw new java.io.IOException("Signing certificate mismatch. This update cannot be installed safely.");
        }
    }

    public static void downloadAndPrepareInstall(Context context, UpdateResult update, DownloadCallback callback) {
        String apkUrl = update.apkUrl;
        if (apkUrl == null || !apkUrl.trim().startsWith("https://")) {
            callback.onError("Security Error: Update APK URL must use https://.");
            return;
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(apkUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(30000);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", "AhaBoard-Android/1.1");

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                callback.onError("Download failed: HTTP " + code);
                return;
            }

            int total = conn.getContentLength();
            File outFile = File.createTempFile("download-", ".apk", context.getCacheDir());
            try {
                byte[] buf = new byte[8192];
                long downloaded = 0;

                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(outFile)) {
                    int read;
                    while ((read = in.read(buf)) != -1) {
                        if (downloaded + read > 64L * 1024 * 1024) throw new java.io.IOException("APK exceeds 64 MB.");
                        out.write(buf, 0, read);
                        downloaded += read;
                        if (total > 0) {
                            callback.onProgress((int) ((downloaded * 100L) / total));
                        }
                    }
                }

                verifyUpdate(context, outFile, update.remoteCode);
                if (!outFile.renameTo(ApkFileProvider.getUpdateFile(context))) {
                    throw new java.io.IOException("Could not save the update.");
                }
            } finally {
                outFile.delete();
            }

            Uri apkUri = ApkFileProvider.getUpdateUri();
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            callback.onReady(intent);
        } catch (Exception e) {
            callback.onError(e.getMessage() != null ? e.getMessage() : "Download failed");
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}
