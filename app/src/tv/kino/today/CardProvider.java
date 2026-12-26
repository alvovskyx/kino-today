package tv.kino.today;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;

/** content://tv.kino.today.cards/card?time=&title=&note= -> a 16:9 picture readable from the sofa. */
public class CardProvider extends ContentProvider {
    private static final int W = 640, H = 360, PAD = 32;

    @Override public synchronized ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read only");
        File file = null;
        try {
            file = File.createTempFile("card", ".png", getContext().getCacheDir());
            try (FileOutputStream out = new FileOutputStream(file)) {
                draw(part(uri, "time"), part(uri, "title"), part(uri, "note")).compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException e) {
            throw new FileNotFoundException(e.toString());
        } finally {
            if (file != null) file.delete(); // the open descriptor keeps the data
        }
    }

    private static String part(Uri uri, String name) {
        String s = uri.getQueryParameter(name);
        return s == null ? "" : s.length() > 200 ? s.substring(0, 200) : s;
    }

    private static Bitmap draw(String time, String title, String note) {
        Bitmap bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        float hue = Math.floorMod(note.split(" · ")[0].hashCode() * 47, 360); // one colour per channel
        Paint back = new Paint();
        back.setShader(new LinearGradient(0, 0, W, H, Color.HSVToColor(new float[] {hue, .60f, .42f}),
                Color.HSVToColor(new float[] {hue, .75f, .16f}), Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, W, H, back);

        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setColor(0xFFFFD166);
        p.setTextSize(76);
        canvas.drawText(time, PAD, 92, p);

        p.setColor(Color.WHITE);
        StaticLayout text = null;
        for (int size = 54; size >= 38; size -= 4) { // the largest size that fits in three lines
            p.setTextSize(size);
            text = StaticLayout.Builder.obtain(title, 0, title.length(), p, W - 2 * PAD).setMaxLines(3)
                    .setEllipsize(TextUtils.TruncateAt.END).setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
            if (text.getHeight() <= 160 && text.getEllipsisCount(text.getLineCount() - 1) == 0) break;
        }
        canvas.save();
        canvas.translate(PAD, 112);
        text.draw(canvas);
        canvas.restore();

        p.setTypeface(Typeface.DEFAULT);
        p.setColor(0xFFE6E6E6);
        p.setTextSize(34);
        canvas.drawText(TextUtils.ellipsize(note, p, W - 2 * PAD, TextUtils.TruncateAt.END).toString(), PAD, H - 62, p) /* above the launcher's progress bar */;
        return bitmap;
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "image/png"; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
