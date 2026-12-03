package com.hexvai.videomerger;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

/** Thin wrapper around the Storage Access Framework document picker. */
public final class VideoPicker {

    private VideoPicker() {}

    public static void pick(Activity activity, int requestCode) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("video/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            activity.startActivityForResult(intent, requestCode);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "No file picker available on this device.", Toast.LENGTH_LONG).show();
        }
    }

    /** Returns the picked Uri (with persistable read access taken when possible) or null. */
    public static Uri handleResult(Activity activity, int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null) return null;
        Uri uri = data.getData();
        if (uri == null) return null;
        try {
            activity.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException | UnsupportedOperationException ignored) {
            // Provider does not allow persistable grants; the temporary grant still works.
        }
        return uri;
    }
}
