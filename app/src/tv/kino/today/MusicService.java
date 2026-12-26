package tv.kino.today;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import java.util.Collections;

/** Plays one stream or set, also when its screen is closed. Lives in the main thread; the screen reads the static state. */
public class MusicService extends Service {
    static final int IDLE = 0, LOADING = 1, PLAYING = 2, PAUSED = 3, FAILED = 4;
    static int state = IDLE;
    static String url = "", title = "", note = "";
    static boolean live;
    static Runnable onChange;
    private static MusicService running;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private WifiManager.WifiLock wifi;
    private int tries;
    private boolean resumeOnFocus;

    static void play(Context c, String url, String title, String note, boolean live) {
        c.startForegroundService(new Intent(c, MusicService.class).putExtra("url", url).putExtra("title", title).putExtra("note", note).putExtra("live", live));
    }
    static void toggle() { if (running != null) { if (state == PAUSED || state == FAILED) running.resume(); else running.pause(); } }
    static void skip(int seconds) { if (running != null) running.seek(position() + seconds * 1000); }
    static int position() { return running == null || running.player == null || live || state < PLAYING || state == FAILED ? 0 : running.player.getCurrentPosition(); }
    static int duration() { return running == null || running.player == null || live || state < PLAYING || state == FAILED ? 0 : Math.max(0, running.player.getDuration()); }

    @Override public void onCreate() {
        running = this;
        audio = getSystemService(AudioManager.class);
        wifi = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "music");
        AudioAttributes music = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(music).setOnAudioFocusChangeListener(change -> {
            if (change == AudioManager.AUDIOFOCUS_GAIN) { if (resumeOnFocus) resume(); }
            else if (change != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) { // another app plays: give way, come back only after a short interruption
                boolean back = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT && (state == PLAYING || state == LOADING);
                pause();
                resumeOnFocus = back;
            }
        }, handler).build();
        session = new MediaSession(this, "music");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onStop() { stopSelf(); }
            @Override public void onFastForward() { skip(300); }
            @Override public void onRewind() { skip(-60); }
            @Override public void onSeekTo(long to) { seek((int) to); }
        }, handler);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("music", "Музыка", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent in, int flags, int id) {
        savePosition();
        url = in.getStringExtra("url"); title = in.getStringExtra("title"); note = in.getStringExtra("note"); live = in.getBooleanExtra("live", false);
        startForeground(1, notification());
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_ARTIST, note).build());
        session.setActive(true);
        tries = 0;
        open();
        return START_NOT_STICKY;
    }

    private Notification notification() {
        return new Notification.Builder(this, "music").setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(title).setContentText(note).setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MusicActivity.class), PendingIntent.FLAG_UPDATE_CURRENT)).build();
    }

    private void open() {
        close();
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { set(PAUSED); return; }
        resumeOnFocus = false;
        set(LOADING);
        if (!wifi.isHeld()) wifi.acquire();
        MediaPlayer p = player = new MediaPlayer();
        p.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
        p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        p.setOnPreparedListener(x -> {
            int from = live ? 0 : positions().getInt(url, 0);
            if (from > 0) p.seekTo(from);
            p.start();
            tries = 0;
            set(PLAYING);
            Log.i(RefreshJob.TAG, "playing " + title);
        });
        p.setOnCompletionListener(x -> {
            if (live) again("stream ended");
            else { positions().edit().remove(url).apply(); close(); set(IDLE); stopSelf(); }
        });
        p.setOnErrorListener((x, what, extra) -> { savePosition(); again("error " + what + "/" + extra); return true; });
        try {
            p.setDataSource(this, Uri.parse(url), Collections.singletonMap("User-Agent", "MusicPlayer/1.0"));
            p.prepareAsync();
            handler.postDelayed(timeout, 30_000);
        } catch (Exception e) {
            again(e.toString());
        }
    }

    private final Runnable timeout = () -> { if (state == LOADING) again("no sound for 30 s"); };
    private final Runnable retry = this::open;

    /** Streams drop now and then: three more tries, a little later each time. */
    private void again(String why) {
        Log.w(RefreshJob.TAG, title + ": " + why);
        close();
        if (++tries > 3) { set(FAILED); return; }
        set(LOADING);
        handler.postDelayed(retry, 2_000L * tries);
    }

    private void close() {
        handler.removeCallbacks(retry);
        handler.removeCallbacks(timeout);
        if (player != null) { player.release(); player = null; }
    }

    private void pause() {
        resumeOnFocus = false;
        if (state != PLAYING && state != LOADING) return;
        savePosition();
        if (state == PLAYING && !live) { player.pause(); handler.removeCallbacks(saver); } else close(); // a live stream is joined anew
        if (wifi.isHeld()) wifi.release();
        set(PAUSED);
    }

    private void resume() {
        if (state == PAUSED && player != null) {
            if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return;
            resumeOnFocus = false;
            if (!wifi.isHeld()) wifi.acquire();
            player.start();
            set(PLAYING);
        } else if (state != PLAYING && state != LOADING) { tries = 0; open(); }
    }

    private void seek(int to) {
        if (live || player == null || (state != PLAYING && state != PAUSED)) return;
        player.seekTo(Math.max(0, Math.min(to, Math.max(0, player.getDuration() - 5_000))));
        set(state);
    }

    private SharedPreferences positions() { return getSharedPreferences("positions", 0); }

    private final Runnable saver = new Runnable() {
        @Override public void run() { savePosition(); handler.postDelayed(this, 15_000); }
    };

    private void savePosition() {
        int at = position(), all = duration();
        if (state != PLAYING && state != PAUSED || live || at < 60_000) return;
        if (all > 0 && at > all - 60_000) positions().edit().remove(url).apply(); else positions().edit().putInt(url, at).apply();
    }

    private void set(int now) {
        state = now;
        handler.removeCallbacks(saver);
        if (now == PLAYING && !live) handler.postDelayed(saver, 15_000);
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
                        | (live ? 0 : PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_SEEK_TO))
                .setState(now == PLAYING ? PlaybackState.STATE_PLAYING : now == LOADING ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PAUSED,
                        live ? PlaybackState.PLAYBACK_POSITION_UNKNOWN : position(), 1).build());
        if (onChange != null) onChange.run();
    }

    @Override public void onDestroy() {
        savePosition();
        close();
        handler.removeCallbacksAndMessages(null);
        if (wifi.isHeld()) wifi.release();
        audio.abandonAudioFocusRequest(focus);
        session.release();
        running = null;
        state = IDLE;
        if (onChange != null) onChange.run();
    }

    @Override public IBinder onBind(Intent in) { return null; }
}
