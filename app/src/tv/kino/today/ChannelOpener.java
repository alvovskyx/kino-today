package tv.kino.today;

import android.accessibilityservice.AccessibilityService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.Locale;

/** The TV app has no links to its channels, so after a card is pressed this finds the channel in its grid and presses it. */
public class ChannelOpener extends AccessibilityService {
    private static final long STEP = 400, GIVE_UP = 30_000;
    private static ChannelOpener running;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String wanted;
    private long until;
    private boolean up;

    /** Does nothing when the service is switched off: the grid just stays open. */
    static void open(String channel) {
        if (running == null || channel == null || channel.isEmpty()) return;
        running.wanted = plain(channel);
        running.until = SystemClock.elapsedRealtime() + GIVE_UP;
        running.up = false;
        running.handler.removeCallbacksAndMessages(null);
        running.handler.postDelayed(running::look, STEP);
    }

    private static String plain(CharSequence s) {
        return s.toString().toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private void look() {
        if (SystemClock.elapsedRealtime() > until) { Log.w(RefreshJob.TAG, "channel not found: " + wanted); return; }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && RefreshJob.TV_APP.contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) {
            AccessibilityNodeInfo node = find(root, false);
            while (node != null && !node.isClickable()) node = node.getParent();
            if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                Log.i(RefreshJob.TAG, "opened " + wanted);
                return;
            }
            AccessibilityNodeInfo grid = find(root, true);
            if (grid != null && !grid.performAction(up ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) up = !up;
        }
        handler.postDelayed(this::look, STEP);
    }

    /** The scrolling grid, or the picture described with the channel's name. */
    private AccessibilityNodeInfo find(AccessibilityNodeInfo node, boolean grid) {
        if (grid ? node.isScrollable() : node.getContentDescription() != null && plain(node.getContentDescription()).equals(wanted)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i), found = child == null ? null : find(child, grid);
            if (found != null) return found;
        }
        return null;
    }

    @Override protected void onServiceConnected() { running = this; }
    @Override public void onDestroy() { running = null; handler.removeCallbacksAndMessages(null); super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }
}
