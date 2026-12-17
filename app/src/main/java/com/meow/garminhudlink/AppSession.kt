package com.meow.garminhudlink

import android.app.Activity
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Live activity registry so the self-kill path (notification Stop button + the 10-minute
 * no-connection watchdog) can finish the UI before the process goes down.
 */
object AppSession {
    val activities = CopyOnWriteArrayList<Activity>()
}