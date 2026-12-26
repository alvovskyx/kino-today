package tv.kino.today;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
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

/** content://tv.kino.today.cards/card?time=&live=&title=&note=&poster=&tint= -> a 16:9 picture readable from the sofa. */
public class CardProvider extends ContentProvider {
    /** Raise after a change of the drawing: launchers keep pictures by address. */
    static final String LOOK = "3";
    private static final int W = 640, H = 360, PAD = 44, POSTER = 240, BASE = H - 48; // PAD: a focused neighbour covers ~25; BASE clears the progress bar
    private static final float SCALE = 1.2f;
    private static final Paint SMOOTH = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);

    static File posterFile(Context c, String id) { return new File(c.getFilesDir(), "poster_" + id); }

    @Override public synchronized ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read only");
        String id = part(uri, "poster");
        Bitmap poster = id.matches("[0-9a-f]{1,16}") ? BitmapFactory.decodeFile(posterFile(getContext(), id).getPath()) : null;
        File file = null;
        try {
            file = File.createTempFile("card", ".png", getContext().getCacheDir());
            try (FileOutputStream out = new FileOutputStream(file)) {
                draw(part(uri, "time"), !part(uri, "live").isEmpty(), part(uri, "title"), part(uri, "note"), poster, !part(uri, "tint").isEmpty())
                        .compress(Bitmap.CompressFormat.PNG, 100, out);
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

    private static Bitmap draw(String time, boolean live, String title, String note, Bitmap poster, boolean tint) {
        Bitmap bitmap = Bitmap.createBitmap((int) (W * SCALE), (int) (H * SCALE), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.scale(SCALE, SCALE);
        Paint fill = new Paint();
        if (poster == null) {
            fill.setShader(new LinearGradient(0, 0, W, H, tint ? 0xFF6A3FB5 : 0xFF2A2F3A, tint ? 0xFF1C1233 : 0xFF14161C, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, W, H, fill);
        } else {
            // The poster's own colours, blurred, are the background; the poster itself stands at the right.
            Bitmap blur = crop(poster, 8, 5);
            for (int w = 16; w <= 128; w *= 2) blur = Bitmap.createScaledBitmap(blur, w, w * 9 / 16, true);
            canvas.drawBitmap(blur, null, new RectF(0, 0, W, H), SMOOTH);
            canvas.drawColor(0xA6101218);
            RectF place = new RectF(W - POSTER, 0, W, H);
            int layer = canvas.saveLayer(place, null);
            canvas.drawBitmap(crop(poster, (int) (POSTER * SCALE), (int) (H * SCALE)), null, place, SMOOTH);
            fill.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            fill.setShader(new LinearGradient(place.left, 0, place.left + 56, 0, 0x00000000, 0xFF000000, Shader.TileMode.CLAMP));
            canvas.drawRect(place, fill);
            canvas.restoreToCount(layer);
        }

        int width = (poster == null ? W - PAD : W - POSTER + 6) - PAD;
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        p.setTextSize(30);
        p.setColor(live ? 0xFFFFC46B : 0xFFFFFFFF);
        canvas.drawText(time, PAD, 56, p);

        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(25);
        p.setColor(0xB3FFFFFF);
        canvas.drawText(TextUtils.ellipsize(note, p, width, TextUtils.TruncateAt.END).toString(), PAD, BASE, p);

        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setColor(Color.WHITE);
        StaticLayout text = null;
        for (int size = 42; size >= 30; size -= 3) { // the largest size that fits
            p.setTextSize(size);
            text = StaticLayout.Builder.obtain(title, 0, title.length(), p, width).setMaxLines(size > 33 ? 3 : 5).setIncludePad(false)
                    .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).setLineSpacing(0, .96f)
                    .setEllipsize(TextUtils.TruncateAt.END).setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
            float widest = 0;
            for (String word : title.split("\\s+")) widest = Math.max(widest, p.measureText(word)); // never break inside a word
            if (widest <= width && text.getHeight() <= 188 && text.getEllipsisCount(text.getLineCount() - 1) == 0) break;
        }
        canvas.translate(PAD, BASE - (note.isEmpty() ? 0 : 38) - text.getHeight());
        text.draw(canvas);
        return bitmap;
    }

    /** The middle of the picture in the given shape; of a tall one, more of its top, where the faces are. */
    private static Bitmap crop(Bitmap b, int w, int h) {
        float k = Math.min(b.getWidth() / (float) w, b.getHeight() / (float) h);
        int cw = Math.max(1, (int) (w * k)), ch = Math.max(1, (int) (h * k)), x = (b.getWidth() - cw) / 2, y = (b.getHeight() - ch) / 3;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Bitmap half = b;
        Rect from = new Rect(x, y, x + cw, y + ch);
        while (from.width() > 2 * w) { // plain filtering skips pixels when it shrinks more than twice
            half = Bitmap.createScaledBitmap(half, Math.max(1, half.getWidth() / 2), Math.max(1, half.getHeight() / 2), true);
            from = new Rect(from.left / 2, from.top / 2, Math.max(from.left / 2 + 1, from.right / 2), Math.max(from.top / 2 + 1, from.bottom / 2));
        }
        new Canvas(out).drawBitmap(half, from, new Rect(0, 0, w, h), SMOOTH);
        return out;
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "image/png"; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
