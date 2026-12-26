package ru.maxlauncher;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.util.AtomicFile;
import androidx.exifinterface.media.ExifInterface;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

final class GridPhoto {
    private final ContentResolver resolver;
    private final AtomicFile file;

    GridPhoto(Context context) {
        resolver = context.getContentResolver();
        file = new AtomicFile(new File(context.getFilesDir(), "grid-background.jpg"));
    }

    Bitmap read() {
        try (InputStream input = file.openRead()) {
            return BitmapFactory.decodeStream(input);
        } catch (IOException e) {
            return null;
        }
    }

    Bitmap save(Uri uri) throws IOException {
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) throw new IOException();
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = resolver.openInputStream(uri)) {
            BitmapFactory.decodeStream(input, null, options);
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException();
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1024) {
            options.inSampleSize *= 2;
        }
        Bitmap source;
        try (InputStream input = resolver.openInputStream(uri)) {
            source = BitmapFactory.decodeStream(input, null, options);
        }
        if (source == null) throw new IOException();
        source = orient(source, uri);
        Bitmap photo = ThumbnailUtils.extractThumbnail(source, 320, 385, ThumbnailUtils.OPTIONS_RECYCLE_INPUT);
        FileOutputStream output = file.startWrite();
        try {
            if (!photo.compress(Bitmap.CompressFormat.JPEG, 90, output)) throw new IOException();
            file.finishWrite(output);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            file.failWrite(output);
            throw e;
        }
        return photo;
    }

    private Bitmap orient(Bitmap source, Uri uri) {
        int orientation;
        try (InputStream input = resolver.openInputStream(uri)) {
            if (input == null) return source;
            orientation = new ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException e) {
            return source;
        }
        Matrix transform = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: transform.setScale(-1, 1); break;
            case ExifInterface.ORIENTATION_ROTATE_180: transform.setRotate(180); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: transform.setScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                transform.setRotate(90);
                transform.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90: transform.setRotate(90); break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                transform.setRotate(270);
                transform.postScale(-1, 1);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270: transform.setRotate(270); break;
            default: return source;
        }
        Bitmap rotated = Bitmap.createBitmap(source, 0, 0, source.getWidth(), source.getHeight(), transform, true);
        if (rotated != source) source.recycle();
        return rotated;
    }
}
