package tv.kino.today;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

public class StartActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        RefreshJob.schedule(this);
        Intent tv = new Intent(Intent.ACTION_MAIN).setClassName(RefreshJob.TV_APP, RefreshJob.TV_APP + ".MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK); // back to the grid, even from a playing channel
        if (!getIntent().getBooleanExtra("quiet", false)) {
            try { startActivity(tv); ChannelOpener.open(getIntent().getStringExtra("channel")); } catch (android.content.ActivityNotFoundException ignored) { }
        }
        finish();
    }
}
