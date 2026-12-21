package app.transfur;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.*;

public final class QuickTile extends TileService {
    public void onStartListening() {
        Tile tile=getQsTile();
        if(tile==null) return;
        tile.setState(Transfers.running?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);
        tile.setSubtitle(Transfers.running?"Open transfers":"Send or receive");
        tile.updateTile();
    }
    public void onClick() {
        Intent open=new Intent(this,Phone.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if(Build.VERSION.SDK_INT>=34) startActivityAndCollapse(PendingIntent.getActivity(this,4,open,PendingIntent.FLAG_IMMUTABLE));
        else launchLegacy(open);
    }
    // API 29–33 have no PendingIntent overload. Never invoke this on Android 14+.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private void launchLegacy(Intent open) {
        if(Build.VERSION.SDK_INT<34) startActivityAndCollapse(open);
    }
}
