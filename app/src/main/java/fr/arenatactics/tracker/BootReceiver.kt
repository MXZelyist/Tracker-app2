package fr.arenatactics.tracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Après un redémarrage (ou un changement d'heure), on reprogramme tout. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Sched.channels(c)
        Sched.scheduleAll(c)
    }
}
