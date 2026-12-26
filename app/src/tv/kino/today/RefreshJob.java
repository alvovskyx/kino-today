package tv.kino.today;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.tv.TvContract.WatchNextPrograms;
import android.net.Uri;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Keeps the system "watch next" list equal to the films that are on now or start within the next hours. */
public class RefreshJob extends JobService {
    static final String TAG = "KinoToday", TV_APP = "tv.vitrina.tvclient";
    static final String FEED = "https://raw.githubusercontent.com/@REPO@/data/kino.json";
    static final long MINUTE = 60_000, HOUR = 60 * MINUTE, AHEAD = 12 * HOUR, FEED_AGE = 6 * HOUR;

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
        SharedPreferences prefs = c.getSharedPreferences("feed", 0);
        long now = System.currentTimeMillis();
        long age = now - prefs.getLong("at", 0);
        if (age < 0 || age > FEED_AGE) {
            try {
                String fresh = download();
                new JSONArray(fresh); // a broken file must not replace a good one
                prefs.edit().putString("json", fresh).putLong("at", now).apply();
            } catch (Exception e) {
                Log.w(TAG, "feed not loaded, using the saved one", e);
            }
        }
        publish(c, new JSONArray(prefs.getString("json", "[]")), now);
    }

    private static String download() throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(FEED).openConnection();
        conn.setConnectTimeout(15_000);
        conn.setReadTimeout(15_000);
        try (InputStream in = conn.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0 && out.size() < 1_000_000; ) out.write(buffer, 0, n);
            return out.toString("UTF-8");
        } finally {
            conn.disconnect();
        }
    }

    private static void publish(Context c, JSONArray films, long now) throws Exception {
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
            if (now > (start + end) / 2 || start > now + AHEAD) continue; // more than half gone: too late to join
            boolean live = start <= now, tomorrow = !live && !day.format(new Date(start)).equals(day.format(new Date(now)));
            String title = f.getString("title"), channel = f.getString("channel"), at = time.format(new Date(start));
            String year = f.optInt("year") > 0 ? String.valueOf(f.getInt("year")) : "";
            Uri card = new Uri.Builder().scheme("content").authority("tv.kino.today.cards").path("card")
                    .appendQueryParameter("time", live ? "Сейчас" : at).appendQueryParameter("title", title)
                    .appendQueryParameter("note", channel + (year.isEmpty() ? "" : " · " + year) + (tomorrow ? " · завтра" : live ? " · до " + time.format(new Date(end)) : ""))
                    .build();
            ContentValues v = new ContentValues();
            v.put(WatchNextPrograms.COLUMN_TYPE, WatchNextPrograms.TYPE_MOVIE);
            v.put(WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, WatchNextPrograms.WATCH_NEXT_TYPE_NEXT);
            v.put(WatchNextPrograms.COLUMN_TITLE, at + "  " + title);
            v.put(WatchNextPrograms.COLUMN_SHORT_DESCRIPTION, channel);
            v.put(WatchNextPrograms.COLUMN_POSTER_ART_URI, card.toString());
            v.put(WatchNextPrograms.COLUMN_INTENT_URI, "intent:#Intent;action=android.intent.action.MAIN;component=" + TV_APP + "/.MainActivity;end");
            v.put(WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, live ? now - start : 0);
            v.put(WatchNextPrograms.COLUMN_DURATION_MILLIS, end - start);
            // Launchers put the newest first: this makes the earliest film the newest.
            v.put(WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, 4_102_444_800_000L - start);
            String key = channel + start;
            v.put(WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, key);
            Long id = old.remove(key); // the same row stays, so that focus does not jump
            if (id == null) c.getContentResolver().insert(WatchNextPrograms.CONTENT_URI, v);
            else c.getContentResolver().update(ContentUris.withAppendedId(WatchNextPrograms.CONTENT_URI, id), v, null, null);
            shown++;
        }
        for (long id : old.values()) c.getContentResolver().delete(ContentUris.withAppendedId(WatchNextPrograms.CONTENT_URI, id), null, null);
        Log.i(TAG, "shown " + shown + ", removed " + old.size());
    }
}
