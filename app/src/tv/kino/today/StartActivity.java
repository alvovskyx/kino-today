package tv.kino.today;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

public class StartActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        RefreshJob.schedule(this);
        Intent tv = new Intent(Intent.ACTION_MAIN).setClassName(RefreshJob.TV_APP, RefreshJob.TV_APP + ".MainActivity");
        if (!getIntent().getBooleanExtra("quiet", false)) {
            try { startActivity(tv); } catch (android.content.ActivityNotFoundException ignored) { }
        }
        finish();
    }
}
