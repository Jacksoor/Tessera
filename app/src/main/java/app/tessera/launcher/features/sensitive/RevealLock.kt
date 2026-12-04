package app.tessera.launcher.features.sensitive

import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import android.app.Application
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.tessera.launcher.data.settings.SettingsRepository
import app.tessera.launcher.features.feedback.Feedback
import app.tessera.launcher.graph
import app.tessera.launcher.settings.PreferenceGroup
import app.tessera.launcher.settings.PreferenceItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * "Require fingerprint or screen lock to reveal" (Settings › Tab visibility, off by default).
 *
 * When on, the reveal pull (drawer and home, either side) asks the platform [BiometricPrompt]
 * (strong biometrics or the device PIN/pattern/password) before hidden tabs unlock; cancelling keeps
 * them hidden. The same check guards Settings › Tab visibility and the Hidden apps list while hidden
 * tabs exist (otherwise anyone could switch them off there), and turning the setting on or off.
 *
 * Without any screen lock on the device there is nothing to check against: the setting can't be
 * turned on, and if the lock was removed later the reveal works without a prompt (removing it needs
 * the old credential anyway).
 */
object RevealLock {
    /** "true" when the reveal asks first (custom string key: no schema change). */
    val KEY = SettingsRepository.Keys.custom("sensitive_reveal_auth")
    private const val AUTHENTICATORS = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

    /** Mirror of the setting for the gesture handlers (which can't suspend on a flow). */
    @Volatile var required: Boolean = false
        private set

    fun install(app: Application) {
        val graph = app.graph
        graph.appScope.launch {
            graph.settings.raw.map { it[KEY] == "true" }.distinctUntilChanged().collect { required = it }
        }
    }

    /** True when the device can check the user at all (a screen lock is set). */
    fun available(context: Context): Boolean =
        context.getSystemService(BiometricManager::class.java)?.canAuthenticate(AUTHENTICATORS) ==
            BiometricManager.BIOMETRIC_SUCCESS

    /**
     * Shows the system prompt; true once the user is verified, false on cancel/failure/lockout.
     * True without a prompt when no screen lock is set (see the class comment).
     */
    suspend fun authenticate(context: Context, title: String, subtitle: String? = null): Boolean {
        if (!available(context)) return true
        return suspendCancellableCoroutine { cont ->
            val cancel = CancellationSignal()
            cont.invokeOnCancellation { cancel.cancel() }
            val prompt = BiometricPrompt.Builder(context)
                .setTitle(title)
                .apply { if (subtitle != null) setSubtitle(subtitle) }
                .setAllowedAuthenticators(AUTHENTICATORS)
                .setConfirmationRequired(false)
                .build()
            prompt.authenticate(cancel, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (cont.isActive) cont.resume(false)
                }
                // onAuthenticationFailed = one wrong finger; the prompt stays up and lets the user retry
            })
        }
    }

    /**
     * Runs [action] on the main thread right away when the lock is off, or after a successful prompt.
     * Used by the reveal pulls: a cancelled prompt simply leaves the tabs hidden.
     */
    fun runGuarded(context: Context, scope: CoroutineScope, action: () -> Unit) {
        if (!required) { action(); return }
        scope.launch {
            val ok = authenticate(context, context.getString(R.string.reveal_prompt_show_tabs))
            Feedback.action(if (ok) "reveal: authenticated" else "reveal: prompt cancelled")
            if (ok) withContext(Dispatchers.Main) { action() }
        }
    }

    /** Turns the setting on or off; both directions ask first. */
    suspend fun setRequired(context: Context, on: Boolean) {
        if (on && !available(context)) {
            Toast.makeText(context, context.getString(R.string.reveal_need_screen_lock), Toast.LENGTH_LONG).show()
            return
        }
        val ok = authenticate(
            context,
            context.getString(if (on) R.string.reveal_prompt_protect else R.string.reveal_prompt_unprotect),
            if (on) context.getString(R.string.reveal_prompt_confirm) else null,
        )
        if (ok) context.graph.settings.set(KEY, on.toString())
    }

    /**
     * Shows [content] when no check is needed ([guarded] false or the lock is off), or after the user
     * passed the prompt. The prompt opens by itself the first time; once passed, the content stays
     * open for this visit (also if [guarded] turns true meanwhile, e.g. a tab was just made
     * sensitive), and locks again when the screen leaves the foreground (then the Unlock button asks).
     */
    @Composable
    fun Guarded(guarded: Boolean?, title: String, locked: @Composable (unlock: () -> Unit) -> Unit, content: @Composable () -> Unit) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val lockOn by remember(context) { context.graph.settings.raw.map { it[KEY] == "true" } }.collectAsState(null)
        var open by remember { mutableStateOf(false) }
        var asking by remember { mutableStateOf(false) }
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            // ON_STOP, not ON_PAUSE: the PIN screen of the prompt itself pauses (and may stop) us
            val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP && !asking) open = false }
            owner.lifecycle.addObserver(obs)
            onDispose { owner.lifecycle.removeObserver(obs) }
        }
        val needed = when {
            lockOn == null || guarded == null -> null // still loading: show nothing yet
            else -> lockOn == true && guarded
        }
        val unlock: () -> Unit = {
            if (!asking) {
                asking = true
                scope.launch {
                    open = authenticate(context, title)
                    asking = false
                }
            }
        }
        LaunchedEffect(needed) {
            if (needed == false) open = true
            else if (needed == true && !open) unlock() // once per visit; after a cancel or re-lock: the button
        }
        when {
            open -> content()
            needed == true -> locked(unlock)
            else -> Unit
        }
    }

    /** Default locked placeholder for a whole settings page. */
    @Composable
    fun LockedPage(text: String, unlock: () -> Unit) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = unlock) { Text(stringResource(R.string.action_unlock)) }
        }
    }
}

/** Settings › App drawer › Hidden apps: behind [RevealLock] while hidden tabs exist. */
@Composable
fun HiddenAppsGuard(content: @Composable () -> Unit) {
    val graph = LocalContext.current.graph
    val tabs by graph.db.tabs().observeTabs().collectAsState(null)
    RevealLock.Guarded(
        guarded = tabs?.any { it.sensitive },
        title = stringResource(R.string.reveal_prompt_show_apps),
        locked = { unlock ->
            PreferenceGroup(stringResource(R.string.settings_group_hidden_apps), listOf { i, l ->
                PreferenceItem(
                    stringResource(R.string.reveal_hidden_apps_locked), stringResource(R.string.reveal_tap_to_unlock), i, l,
                    Icons.Outlined.Lock, onClick = unlock,
                )
            })
        },
        content = content,
    )
}
