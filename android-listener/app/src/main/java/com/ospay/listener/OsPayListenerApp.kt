package com.ospay.listener

import android.app.Application
import com.ospay.listener.sync.EventSyncWorker
import com.ospay.listener.sync.HeartbeatWorker

class OsPayListenerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        EventSyncWorker.schedulePeriodic(this)
        HeartbeatWorker.schedulePeriodic(this)
    }
}
