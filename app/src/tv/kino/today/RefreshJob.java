package tv.kino.today;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.media.tv.TvContract.WatchNextPrograms;
import android.net.Uri;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Keeps the system "watch next" list equal to the films that are on now or start within the next hours. */
public class RefreshJob extends JobService {
    static final String TAG = "KinoToday", TV_APP = "tv.vitrina.tvclient";
    static final String DATA = "https://raw.githubusercontent.com/@REPO@/data/";
    static final long MINUTE = 60_000, HOUR = 60 * MINUTE, AHEAD = 12 * HOUR, FEED_AGE = 6 * HOUR;
    static final int MUSIC_AT = 2; // the third card is the last one seen without scrolling

    static void schedule(Context c) {
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        ComponentName me = new ComponentName(c, RefreshJob.class);
        jobs.schedule(new JobInfo.Builder(1, me).setPeriodic(15 * MINUTE).setPersisted(true).build());
        jobs.schedule(new JobInfo.Builder(2, me).setOverrideDeadline(0).build()); // now
    }

    @Override public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            try { refresh(this); } catch (Exception e) { Log.w(TAG, "refresh failed", e); }
            jobFinished(params, false);
        }).start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) { return false; }

    static synchronized void refresh(Context c) throws Exception {
        long now = System.currentTimeMillis();
        JSONArray films = new JSONArray(load(c, "json", "at", "kino.json", "[]"));
        JSONObject music = new JSONObject(load(c, "music", "music_at", "music.json", "{}"));
        publish(c, films, music, now); // at once with the pictures at hand, again when new ones have arrived
        if (loadPosters(c, films, music, now)) publish(c, films, music, now);
    }

    /** The list as saved, downloaded again when it is old. */
    private static String load(Context c, String key, String atKey, String file, String none) {
        SharedPreferences prefs = c.getSharedPreferences("feed", 0);
        long now = System.currentTimeMillis(), age = now - prefs.getLong(atKey, 0);
        if (age < 0 || age > FEED_AGE) {
            try {
                String fresh = download(DATA + file).toString("UTF-8");
                if (none.equals("[]")) new JSONArray(fresh); else new JSONObject(fresh).getJSONArray("stations"); // a broken file must not replace a good one
                prefs.edit().putString(key, fresh).putLong(atKey, now).apply();
            } catch (Exception e) {
                Log.w(TAG, file + " not loaded, using the saved one", e);
            }
        }
        return prefs.getString(key, none);
    }

    private static boolean soon(JSONObject f, long now) throws Exception {
        long start = f.getLong("start") * 1000, end = f.getLong("end") * 1000;
        return now <= (start + end) / 2 && start <= now + AHEAD; // more than half gone: too late to join
    }

    private static String posterId(JSONObject f) {
        String url = f.optString("poster");
        return url.startsWith("https://") ? Integer.toHexString(url.hashCode()) : "";
    }

    /** Fetches the missing posters of the films on show and deletes those no longer in the list. */
    private static boolean loadPosters(Context c, JSONArray films, JSONObject music, long now) throws Exception {
        Set<String> keep = new HashSet<>();
        boolean added = false;
        for (int i = 0; i < films.length(); i++) {
            JSONObject f = films.getJSONObject(i);
            String id = posterId(f);
            if (id.isEmpty()) continue;
            File file = CardProvider.posterFile(c, id);
            keep.add(file.getName());
            if (!file.exists() && soon(f, now)) added |= loadPicture(c, f.getString("poster"), file);
        }
        JSONArray sets = music.optJSONArray("sets");
        for (int i = 0; sets != null && i < sets.length(); i++) {
            String id = sets.getJSONObject(i).optString("cover");
            if (!id.matches("[0-9a-f]{12}")) continue;
            File file = CardProvider.posterFile(c, id);
            if (keep.add(file.getName()) && !file.exists()) added |= loadPicture(c, DATA + "cover_" + id + ".jpg", file);
        }
        for (File old : c.getFilesDir().listFiles()) if (old.getName().startsWith("poster_") && !keep.contains(old.getName())) old.delete();
        return added;
    }

    private static boolean loadPicture(Context c, String address, File file) {
        try {
            byte[] picture = download(address).toByteArray();
            if (BitmapFactory.decodeByteArray(picture, 0, picture.length) == null) return false;
            File part = new File(c.getCacheDir(), file.getName());
            try (FileOutputStream out = new FileOutputStream(part)) { out.write(picture); }
            return part.renameTo(file); // never a half-written picture
        } catch (IOException e) {
            Log.w(TAG, "no picture " + address + ": " + e);
            return false;
        }
    }

    private static ByteArrayOutputStream download(String address) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(address).openConnection();
        conn.setConnectTimeout(15_000);
        conn.setReadTimeout(15_000);
        try (InputStream in = conn.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0 && out.size() < 1_000_000; ) out.write(buffer, 0, n);
            return out;
        } finally {
            conn.disconnect();
        }
    }

    private static void publish(Context c, JSONArray films, JSONObject music, long now) throws Exception {
        Map<String, Long> old = new HashMap<>();
        try (Cursor q = c.getContentResolver().query(WatchNextPrograms.CONTENT_URI,
                new String[] {WatchNextPrograms._ID, WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID}, null, null, null)) {
            while (q != null && q.moveToNext()) old.put(q.getString(1), q.getLong(0));
        }
        SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.ROOT), day = new SimpleDateFormat("yyyyMMdd", Locale.ROOT);
        int shown = 0;
        for (int i = 0; i < films.length(); i++) {
            JSONObject f = films.getJSONObject(i);
            long start = f.getLong("start") * 1000, end = f.getLong("end") * 1000;
            if (!soon(f, now)) continue;
            boolean live = start <= now, tomorrow = !live && !day.format(new Date(start)).equals(day.format(new Date(now)));
            String title = f.getString("title"), channel = f.getString("channel"), at = time.format(new Date(start));
            String year = f.optInt("year") > 0 ? String.valueOf(f.getInt("year")) : "";
            String genre = f.optString("genre"), poster = posterId(f);
            if (!genre.isEmpty()) genre = genre.substring(0, 1).toUpperCase(Locale.ROOT) + genre.substring(1);
            if (shown == MUSIC_AT) publishMusic(c, old, music);
            Uri card = card(live ? "Сейчас, до " + time.format(new Date(end)) : tomorrow ? "Завтра, " + at : at, live, title,
                    genre.isEmpty() || year.isEmpty() ? genre + year : genre + " · " + year,
                    CardProvider.posterFile(c, poster).exists() ? poster : "", false);
            put(c, old, channel + start, channel, at + "  " + title, card, new Intent(c, StartActivity.class).putExtra("channel", channel),
                    live ? now - start : 0, end - start, shown < MUSIC_AT ? shown : shown + 2);
            shown++;
        }
        if (shown <= MUSIC_AT) publishMusic(c, old, music);
        for (long id : old.values()) c.getContentResolver().delete(ContentUris.withAppendedId(WatchNextPrograms.CONTENT_URI, id), null, null);
        Log.i(TAG, "shown " + shown + ", removed " + old.size());
    }

    /** Two cards after the first films: the last station heard and the newest set. */
    private static void publishMusic(Context c, Map<String, Long> old, JSONObject music) throws Exception {
        JSONArray stations = music.optJSONArray("stations"), sets = music.optJSONArray("sets");
        if (stations != null && stations.length() > 0) {
            String last = c.getSharedPreferences("music", 0).getString("station_name", "");
            Uri card = card("Радио", true, last.isEmpty() ? "Станции без рекламы" : last, last.isEmpty() ? "Выбрать станцию" : "Включить снова", "", true);
            put(c, old, "music:radio", "Радио", "Музыка", card, new Intent(c, MusicActivity.class).putExtra("section", "radio"), 0, 0, MUSIC_AT);
        }
        if (sets != null && sets.length() > 0) {
            JSONObject s = sets.getJSONObject(0);
            String cover = s.optString("cover");
            Uri card = card("Диджей-сеты", true, s.getString("show"), "Новый, " + MusicActivity.day(s.getLong("date")),
                    CardProvider.posterFile(c, cover).exists() ? cover : "", true);
            put(c, old, "music:sets", "Диджей-сеты", s.getString("title"), card, new Intent(c, MusicActivity.class).putExtra("section", "sets"), 0, 0, MUSIC_AT + 1);
        }
    }

    private static Uri card(String time, boolean live, String title, String note, String poster, boolean tint) {
        return new Uri.Builder().scheme("content").authority("tv.kino.today.cards").path("card")
                .appendQueryParameter("time", time).appendQueryParameter("live", live ? "1" : "").appendQueryParameter("title", title)
                .appendQueryParameter("note", note).appendQueryParameter("poster", poster).appendQueryParameter("tint", tint ? "1" : "")
                .appendQueryParameter("look", CardProvider.LOOK).build();
    }

    /** One card; launchers print the caption under the picture and put the newest first, so the first place is the newest. */
    private static void put(Context c, Map<String, Long> old, String key, String caption, String description, Uri card, Intent open,
            long position, long duration, int place) {
        ContentValues v = new ContentValues();
        v.put(WatchNextPrograms.COLUMN_TYPE, WatchNextPrograms.TYPE_MOVIE);
        v.put(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, WatchNextPrograms.WATCH_NEXT_TYPE_NEXT);
        v.put(WatchNextPrograms.COLUMN_TITLE, caption);
        v.put(WatchNextPrograms.COLUMN_SHORT_DESCRIPTION, description);
        v.put(WatchNextPrograms.COLUMN_POSTER_ART_URI, card.toString());
        v.put(WatchNextPrograms.COLUMN_INTENT_URI, open.toUri(Intent.URI_INTENT_SCHEME));
        v.put(WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, position);
        v.put(WatchNextPrograms.COLUMN_DURATION_MILLIS, duration);
        v.put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, 4_102_444_800_000L - place * 1000L);
        v.put(WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, key);
        Long id = old.remove(key); // the same row stays, so that focus does not jump
        if (id == null) c.getContentResolver().insert(WatchNextPrograms.CONTENT_URI, v);
        else c.getContentResolver().update(ContentUris.withAppendedId(WatchNextPrograms.CONTENT_URI, id), v, null, null);
    }
}
