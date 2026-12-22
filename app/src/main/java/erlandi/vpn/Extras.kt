package erlandi.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Store.getBool(context, "startOnBoot", false)) return
        // Stop manual final mengalahkan start-on-boot.
        if (!TunnelStateLogic.shouldStartOnBoot(Store.tunnelState(context), true)) return
        // VPN consent must already be granted; if not, prepare() != null and we cannot start silently.
        if (VpnService.prepare(context) != null) return
        val i = Intent(context, SocksVpnService::class.java).setAction(SocksVpnService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
    }
}

class TunnelTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }
    override fun onClick() {
        super.onClick()
        if (SocksVpnService.runningFlag) {
            Store.markManualStop(this)
            SocksVpnService.manualStopFlag = true
            startService(Intent(this, SocksVpnService::class.java).setAction(SocksVpnService.ACTION_STOP))
        } else {
            val consent = VpnService.prepare(this)
            if (consent != null) {
                val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= 34) {
                    val pi = android.app.PendingIntent.getActivity(this, 0, i,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
                    startActivityAndCollapse(pi)
                } else {
                    @Suppress("DEPRECATION") startActivityAndCollapse(i)
                }
            } else {
                val i = Intent(this, SocksVpnService::class.java).setAction(SocksVpnService.ACTION_START)
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            }
        }
        updateTile()
    }
    private fun updateTile() {
        val tile = qsTile ?: return
        tile.state = if (SocksVpnService.runningFlag && !Store.tunnelState(this).manualStop)
            Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Erlandi VPN"
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = SocksVpnService.state
        tile.updateTile()
    }
}
