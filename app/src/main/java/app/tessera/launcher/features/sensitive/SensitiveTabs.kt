package app.tessera.launcher.features.sensitive

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import app.tessera.launcher.data.settings.SettingsRepository
import app.tessera.launcher.hooks.LauncherHooks

/**
 * Sensitive drawer tabs: hidden until revealed. Core's drawer reveals them with a long pull past
 * the last visible tab, or past All pulling right when they sit on the left
 * (`sensitive_reveal_side`; distance from [REVEAL_THRESHOLD_KEY]) and re-locks on drawer close / stop;
 * here we additionally re-lock when the screen turns off.
 */
object SensitiveTabs {
    /** Settings key (float as string, 0.2..0.6) for how far the pull past the last tab must go. */
    val REVEAL_THRESHOLD_KEY = SettingsRepository.Keys.custom("sensitive_reveal_threshold")
    const val REVEAL_DEFAULT = 0.35f
    val REVEAL_RANGE = 0.2f..0.6f

    fun install(app: Application) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                LauncherHooks.relockSensitiveTabs()
            }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
    }
}
