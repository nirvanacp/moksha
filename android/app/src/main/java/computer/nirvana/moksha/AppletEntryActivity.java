package computer.nirvana.moksha;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;

/**
 * An invisible trampoline for shortcuts and drawer entries. The launcher starts those with
 * CLEAR_TASK, which would end a running applet's task, so they start this activity instead, and
 * it brings forward the applet's own window with the canonical intent. A shortcut names the
 * applet in its data; a drawer entry is an alias of this activity that names it in its meta-data.
 * An applet that can't open offline (`Shell.opensNow`) opens the manager's offline notice instead.
 */
public final class AppletEntryActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        ComponentName component = intent.getComponent();
        // A drawer alias is exported, so any app can start it with any data and extras: it opens
        // only the applet its meta-data names, at its start. Shortcuts reach this activity itself.
        boolean alias = component != null && !getClass().getName().equals(component.getClassName());
        String appletId = alias ? aliasApplet(component) : Router.appletId(intent);
        if (appletId != null && !Shell.opensNow(this, appletId)) {
            // Offline, an applet that never opened has nothing to show: the manager says so, as Home does.
            startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_OFFLINE, appletId));
        } else if (appletId != null) {
            Intent window = Router.appletIntent(this, appletId);
            String url = alias ? null : intent.getStringExtra(AppletActivity.EXTRA_URL);
            if (url != null) window.putExtra(AppletActivity.EXTRA_URL, url);
            startActivity(window);
        }
        finish();
    }

    static final String APPLET_ID = "computer.nirvana.moksha.APPLET_ID";

    /** The applet a drawer alias names. `getComponentName()` would give this activity, not the alias. */
    private String aliasApplet(ComponentName component) {
        if (component == null) return null;
        try {
            ActivityInfo info = getPackageManager().getActivityInfo(component, PackageManager.GET_META_DATA);
            return info.metaData == null ? null : info.metaData.getString(APPLET_ID);
        } catch (PackageManager.NameNotFoundException gone) {
            return null;
        }
    }
}
