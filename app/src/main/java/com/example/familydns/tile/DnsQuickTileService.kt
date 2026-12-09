package com.example.familydns.tile

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.example.familydns.vpn.FamilyDnsVpnService

@RequiresApi(Build.VERSION_CODES.N)
class DnsQuickTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (FamilyDnsVpnService.isRunning.get()) {
            startService(Intent(this, FamilyDnsVpnService::class.java).apply {
                action = FamilyDnsVpnService.ACTION_STOP
            })
        } else if (VpnService.prepare(this) == null) {
            val intent = Intent(this, FamilyDnsVpnService::class.java).apply {
                action = FamilyDnsVpnService.ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }
        updateTile()
    }

    private fun updateTile() {
        qsTile?.apply {
            state = if (FamilyDnsVpnService.isRunning.get()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
