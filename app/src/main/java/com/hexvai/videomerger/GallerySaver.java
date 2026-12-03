package com.hexvai.videomerger;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Copies the finished temporary MP4 into the public gallery using MediaStore. */
public final class GallerySaver {

    private static final String FOLDER = "HexEncoder";

    private GallerySaver() {}

    /** Turns user text into a safe "<name>.mp4"; empty input gives the automatic name. */
    public static String sanitizeName(String raw) {
        String n = raw == null ? "" : raw.trim().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        n = n.replaceAll("(?i)\\.mp4$", "").trim();
        if (n.length() > 80) n = n.substring(0, 80).trim();
        if (n.isEmpty() || n.replace(".", "").isEmpty()) return newFileName();
        return n + ".mp4";
    }

    public static String newFileName() {
        return "HexEncoder_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4";
    }

    /** Streams the file into MediaStore (64 KB buffer, never the whole file in RAM). Blocking. */
    @SuppressWarnings("deprecation")
    public static Uri save(Context context, File source, String displayName) throws IOException {
        displayName = sanitizeName(displayName);
        if (!source.exists() || source.length() == 0) {
            throw new IOException("The merged file is missing or empty.");
        }
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");

        Uri collection;
        File legacyTarget = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/" + FOLDER);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        } else {
            collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), FOLDER);
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("Could not create the Movies/" + FOLDER + " folder.");
            }
            legacyTarget = new File(dir, displayName);
            if (legacyTarget.exists()) {   // never overwrite on Android 7-9 (Android 10+ renames automatically)
                displayName = displayName.replaceAll("\\.mp4$", "") + "_" + System.currentTimeMillis() + ".mp4";
                legacyTarget = new File(dir, displayName);
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
            }
            values.put(MediaStore.MediaColumns.DATA, legacyTarget.getAbsolutePath());
        }

        Uri target = resolver.insert(collection, values);
        if (target == null) {
            throw new IOException("Gallery refused to create the output file.");
        }

        boolean ok = false;
        try {
            OutputStream out = (legacyTarget != null)
                    ? new FileOutputStream(legacyTarget)
                    : resolver.openOutputStream(target, "w");
            if (out == null) throw new IOException("Could not open the gallery file for writing.");
            InputStream in = new FileInputStream(source);
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                out.flush();
            } finally {
                try { in.close(); } catch (IOException ignored) { /* nothing */ }
                try { out.close(); } catch (IOException ignored) { /* nothing */ }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                resolver.update(target, done, null, null);
            }
            ok = true;
            return target;
        } finally {
            if (!ok) {
                try { resolver.delete(target, null, null); } catch (RuntimeException ignored) { /* nothing */ }
                if (legacyTarget != null) //noinspection ResultOfMethodCallIgnored
                    legacyTarget.delete();
            }
        }
    }
}
