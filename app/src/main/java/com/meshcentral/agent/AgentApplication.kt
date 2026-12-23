package com.meshcentral.agent

import android.app.Application

/** The failures are watched from the first moment. / Los fallos se vigilan desde el primer momento. */
class AgentApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Faults.start(this)
    }
}
