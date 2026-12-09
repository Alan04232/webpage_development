package ai.ahaboard.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Lightweight ContentProvider to serve the downloaded update APK to the
 * Android package installer without requiring AndroidX FileProvider.
 */
public final class ApkFileProvider extends ContentProvider {

    public static final String AUTHORITY = "ai.ahaboard.app.apkprovider";
    public static final String UPDATE_FILE_NAME = "ahaboard-update.apk";

    public static Uri getUpdateUri() {
        return Uri.parse("content://" + AUTHORITY + "/" + UPDATE_FILE_NAME);
    }

    public static File getUpdateFile(android.content.Context context) {
        return new File(context.getCacheDir(), UPDATE_FILE_NAME);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (getContext() == null) {
            throw new FileNotFoundException("No context");
        }
        if (mode != null && !"r".equals(mode)) {
            throw new SecurityException("Read-only provider");
        }
        if (uri == null || !UPDATE_FILE_NAME.equals(uri.getLastPathSegment())) {
            throw new FileNotFoundException("Invalid update URI");
        }
        File file = getUpdateFile(getContext());
        if (!file.exists()) {
            throw new FileNotFoundException("Update APK not found");
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] sa, String so) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] sa) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] sa) { return 0; }
}
