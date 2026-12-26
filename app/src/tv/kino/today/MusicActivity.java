package tv.kino.today;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Rows of stations and DJ sets with the player on top; made for a remote control. */
public class MusicActivity extends Activity {
    private static final int BACK = 0xFF0C0D12, TILE = 0xFF1D2029, ACCENT = 0xFFFFC46B, DIM = 0xB3FFFFFF;
    private static final long DARK_AFTER = 90_000;
    private static final int[] COLORS = {0xFF6A3FB5, 0xFF1F7A6B, 0xFFB5483F, 0xFF33589E};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<View> tiles = new ArrayList<>();
    private final Map<String, Bitmap> covers = new HashMap<>();
    private FrameLayout root;
    private ScrollView scroll;
    private TextView now, status, toggle, back, forward, dark;
    private View firstStation, firstSet;
    private final Map<ImageView, String> pictures = new HashMap<>();
    private String shown = "", notice = "";
    private boolean loading;

    static String day(long seconds) { return new SimpleDateFormat("d MMMM", new Locale("ru")).format(new Date(seconds * 1000)); }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        root = new FrameLayout(this);
        root.setBackgroundColor(BACK);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(playerBar());
        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, 0, dp(40));
        scroll.setVerticalScrollBarEnabled(false);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        dark = text(22, 0x80FFFFFF, false);
        dark.setBackgroundColor(Color.BLACK);
        dark.setVisibility(View.GONE);
        root.addView(dark, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        build(getIntent());
    }

    @Override protected void onNewIntent(Intent in) { super.onNewIntent(in); setIntent(in); build(in); }

    private void build(Intent in) {
        String json = getSharedPreferences("feed", 0).getString("music", "");
        if (json.isEmpty()) { load(); return; }
        notice = "";
        if (!json.equals(shown)) {
            try { fill(new JSONObject(json)); shown = json; } catch (JSONException e) { Log.w(RefreshJob.TAG, "bad music list", e); return; }
        }
        boolean sets = "sets".equals(in.getStringExtra("section")), busy = MusicService.state == MusicService.PLAYING || MusicService.state == MusicService.LOADING;
        View target = sets ? firstSet : firstStation;
        String wanted = busy && MusicService.live != sets ? MusicService.url : sets ? "" : getSharedPreferences("music", 0).getString("station", "");
        boolean known = false;
        for (View t : tiles) if (((String[]) t.getTag())[0].equals(wanted)) { target = t; known = true; }
        if (known && !sets && !(busy && MusicService.live)) target.performClick(); // "Включить снова"
        View focus = target;
        if (focus != null) scroll.post(focus::requestFocus);
        update();
    }

    /** Fetches the first list. The tick shows it once saved, before the covers are in, and also after a screen saver. */
    private void load() {
        if (loading) return;
        loading = true;
        notice = "Загружаю список…";
        update();
        new Thread(() -> {
            try { RefreshJob.refresh(this); } catch (Exception e) { Log.w(RefreshJob.TAG, "music list not loaded", e); }
            runOnUiThread(() -> { // not the handler: onStop empties it
                loading = false;
                if (!getSharedPreferences("feed", 0).contains("music")) notice = "Список не загрузился. Проверьте интернет и нажмите OK";
                covers.clear();
                for (Map.Entry<ImageView, String> p : pictures.entrySet()) p.getKey().setImageBitmap(cover(p.getValue()));
            });
        }).start();
    }

    private void fill(JSONObject music) throws JSONException {
        tiles.clear();
        pictures.clear();
        firstStation = firstSet = null;
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = null;
        String group = "";
        int color = -1;
        JSONArray stations = music.getJSONArray("stations"), sets = music.getJSONArray("sets");
        for (int i = 0; i < stations.length(); i++) {
            JSONObject s = stations.getJSONObject(i);
            if (!s.getString("group").equals(group)) { row = row(page, "Радио: " + (group = s.getString("group")).toLowerCase(Locale.ROOT)); color++; }
            View t = tile(row, s.getString("url"), s.getString("name"), s.getString("note"), s.getInt("kbps") + " кбит/с", true, "", COLORS[color % COLORS.length]);
            if (firstStation == null) firstStation = t;
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        LinearLayout fresh = row(page, "Диджей-сеты: новые"), more = row(page, "Диджей-сеты: прошлые выпуски");
        for (int i = 0; i < sets.length(); i++) {
            JSONObject s = sets.getJSONObject(i);
            int m = s.optInt("minutes");
            String when = day(s.getLong("date")) + (m > 0 ? " · " + (m >= 60 ? m / 60 + " ч " : "") + (m % 60 > 0 ? m % 60 + " мин" : "") : "");
            View t = tile(seen.add(s.getString("show")) ? fresh : more, s.getString("url"), s.getString("show"), s.getString("title"),
                    s.getString("style") + "\n" + when.trim(), false, s.optString("cover"), TILE);
            if (firstSet == null) firstSet = t;
        }
        scroll.removeAllViews();
        scroll.addView(page);
    }

    private LinearLayout row(LinearLayout page, String name) {
        TextView head = text(18, DIM, true);
        head.setText(name);
        head.setPadding(dp(48), dp(18), 0, dp(4));
        page.addView(head);
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        h.setClipToPadding(false);
        h.setPadding(dp(42), 0, dp(42), 0);
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        h.addView(row);
        page.addView(h);
        return row;
    }

    private View tile(LinearLayout row, String url, String name, String line, String foot, boolean live, String cover, int color) {
        LinearLayout t = new LinearLayout(this);
        t.setFocusable(true);
        t.setClickable(true);
        t.setTag(new String[] {url, name});
        t.setBackground(shape(color, live, false));
        t.setOnFocusChangeListener((v, on) -> {
            v.setBackground(shape(color, live, on));
            v.animate().scaleX(on ? 1.05f : 1).scaleY(on ? 1.05f : 1).setDuration(120).start();
        });
        t.setOnClickListener(v -> {
            if (url.equals(MusicService.url) && MusicService.state != MusicService.IDLE) { MusicService.toggle(); return; }
            MusicService.play(this, url, name, line, live);
            if (live) {
                getSharedPreferences("music", 0).edit().putString("station", url).putString("station_name", name).apply();
                RefreshJob.schedule(this); // the home card names the last station
            }
        });
        if (!live) {
            ImageView picture = new ImageView(this);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            picture.setImageBitmap(cover(cover));
            pictures.put(picture, cover);
            LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(dp(92), dp(92));
            place.setMargins(dp(12), dp(12), 0, dp(12));
            t.addView(picture, place);
        }
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setGravity(Gravity.CENTER_VERTICAL);
        words.setPadding(dp(14), dp(8), dp(12), dp(8));
        TextView a = text(18, Color.WHITE, true), b = text(14, 0xE6FFFFFF, false), c = text(13, DIM, false);
        a.setText(name); a.setMaxLines(1); a.setEllipsize(TextUtils.TruncateAt.END);
        b.setText(line); b.setMaxLines(2); b.setEllipsize(TextUtils.TruncateAt.END);
        c.setText(foot); c.setMaxLines(2); c.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(a); words.addView(b); words.addView(c);
        t.addView(words, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(dp(live ? 206 : 320), dp(live ? 100 : 116));
        place.setMargins(dp(6), dp(8), dp(6), dp(8));
        row.addView(t, place);
        tiles.add(t);
        return t;
    }

    private Bitmap cover(String id) {
        if (!id.matches("[0-9a-f]{12}")) return null;
        if (!covers.containsKey(id)) {
            BitmapFactory.Options half = new BitmapFactory.Options();
            half.inSampleSize = 2;
            covers.put(id, BitmapFactory.decodeFile(CardProvider.posterFile(this, id).getPath(), half));
        }
        return covers.get(id);
    }

    private GradientDrawable shape(int color, boolean gradient, boolean focused) {
        int end = gradient ? Color.rgb(Color.red(color) / 3, Color.green(color) / 3, Color.blue(color) / 3) : color;
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {color, end});
        d.setCornerRadius(dp(14));
        if (focused) d.setStroke(dp(3), Color.WHITE);
        return d;
    }

    private View playerBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(48), dp(24), dp(48), dp(12));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        now = text(24, Color.WHITE, true);
        now.setSingleLine();
        now.setEllipsize(TextUtils.TruncateAt.END);
        status = text(15, ACCENT, false);
        status.setSingleLine();
        status.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(now);
        words.addView(status);
        bar.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        back = button(bar, "− 1 мин", () -> MusicService.skip(-60));
        toggle = button(bar, "Пауза", MusicService::toggle);
        forward = button(bar, "+ 5 мин", () -> MusicService.skip(300));
        return bar;
    }

    private TextView button(LinearLayout bar, String name, Runnable action) {
        TextView b = text(16, Color.WHITE, true);
        b.setText(name);
        b.setGravity(Gravity.CENTER);
        b.setFocusable(true);
        b.setClickable(true);
        b.setBackground(shape(TILE, false, false));
        b.setOnFocusChangeListener((v, on) -> v.setBackground(shape(TILE, false, on)));
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(dp(116), dp(48));
        place.setMargins(dp(10), 0, 0, 0);
        bar.addView(b, place);
        return b;
    }

    private TextView text(int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private static String clock(int ms) {
        int s = ms / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private void update() {
        int s = MusicService.state;
        boolean on = s != MusicService.IDLE, set = on && !MusicService.live && s != MusicService.FAILED;
        now.setText(on ? MusicService.title : "Музыка");
        String where = MusicService.duration() > 0 ? clock(MusicService.position()) + " из " + clock(MusicService.duration()) + " · " : "";
        status.setText(!notice.isEmpty() ? notice : !on ? "Выберите станцию или сет" : s == MusicService.LOADING ? "Подключаюсь…"
                : s == MusicService.FAILED ? "Не отвечает. Выберите другое или нажмите «Ещё раз»" : (s == MusicService.PAUSED ? "Пауза · " : "") + where + MusicService.note);
        toggle.setText(s == MusicService.PAUSED ? "Играть" : s == MusicService.FAILED ? "Ещё раз" : "Пауза");
        toggle.setVisibility(on ? View.VISIBLE : View.GONE);
        back.setVisibility(set ? View.VISIBLE : View.GONE);
        forward.setVisibility(set ? View.VISIBLE : View.GONE);
        if (s == MusicService.PLAYING || s == MusicService.LOADING) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); // the sound goes through the TV
        else { getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); light(); }
        dark.setText(MusicService.title);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (shown.isEmpty() && getSharedPreferences("feed", 0).contains("music")) build(getIntent());
            update();
            handler.postDelayed(this, 1000);
        }
    };

    /** While music plays the picture goes black; the name moves about so that it does not burn in. */
    private final Runnable darken = new Runnable() {
        @Override public void run() {
            if (MusicService.state == MusicService.PLAYING) {
                dark.setPadding(dp(60 + (int) (Math.random() * 500)), dp(40 + (int) (Math.random() * 400)), 0, 0);
                dark.setVisibility(View.VISIBLE);
            }
            handler.postDelayed(this, DARK_AFTER);
        }
    };

    private void light() {
        dark.setVisibility(View.GONE);
        handler.removeCallbacks(darken);
        handler.postDelayed(darken, DARK_AFTER);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        boolean wasDark = dark.getVisibility() == View.VISIBLE;
        if (wasDark && e.getAction() == KeyEvent.ACTION_UP) return true;
        light();
        if (wasDark) return true; // the first press only lights the screen
        if (shown.isEmpty() && !loading && e.getAction() == KeyEvent.ACTION_DOWN && e.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER) { build(getIntent()); return true; }
        if (e.getAction() == KeyEvent.ACTION_DOWN) switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_MEDIA_PLAY: case KeyEvent.KEYCODE_MEDIA_PAUSE: MusicService.toggle(); return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: MusicService.skip(300); return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND: MusicService.skip(-60); return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override protected void onStart() { super.onStart(); MusicService.onChange = this::update; handler.post(tick); light(); }
    @Override protected void onStop() { MusicService.onChange = null; handler.removeCallbacksAndMessages(null); super.onStop(); }
}
