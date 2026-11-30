package io.github.beckettech.opentvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

import java.io.File;

/**
 * Optional user art pack: image files the owner copies to Android/data/<package>/files/pack/ (see packs/ASSETS.md).
 * Nothing in the APK depends on it; every theme draws its own art when a file is missing.
 */
final class Pack {
    private static File dir;

    /** Looked up once: getExternalFilesDir can block on storage, and every theme build asks for several files. */
    static File dir(Context c) {
        if (dir != null) return dir;
        File ext = c.getExternalFilesDir(null), d = new File(ext, "pack");
        if (ext != null) dir = d;
        return d;
    }

    /** pack/<name>, decoded at most about one 1080p frame in memory; null if missing or not an image. */
    static Bitmap bitmap(Context c, String name) {
        File f = new File(dir(c), name);
        if (!f.isFile()) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0) return null;
        o.inJustDecodeBounds = false;
        o.inSampleSize = Math.max(1, Math.min(o.outWidth / 1920, o.outHeight / 1080));
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    /** pack/<resource name>.png if present, else the built-in drawable. */
    static Drawable drawable(Context c, int res) {
        Bitmap b = bitmap(c, c.getResources().getResourceEntryName(res) + ".png");
        return b != null ? new BitmapDrawable(c.getResources(), b) : c.getDrawable(res);
    }

    private Pack() {}
}
