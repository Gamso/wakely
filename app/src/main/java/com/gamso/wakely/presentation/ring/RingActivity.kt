package com.gamso.wakely.presentation.ring

import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gamso.wakely.R
import com.gamso.wakely.appContainer
import com.gamso.wakely.domain.model.PatternHash
import com.gamso.wakely.framework.AlarmService
import com.gamso.wakely.framework.RingingAlarm
import com.gamso.wakely.framework.RingingStateHolder
import com.gamso.wakely.framework.isUserUnlocked
import com.gamso.wakely.presentation.common.Format
import com.gamso.wakely.presentation.common.PatternChallengeDialog
import com.gamso.wakely.presentation.theme.WakelyTheme
import com.gamso.wakely.ringingState
import java.time.LocalTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class RingViewModel(private val ringingState: RingingStateHolder, private val readPattern: suspend () -> PatternHash?) :
    ViewModel() {
    val ringing: StateFlow<RingingAlarm?> = ringingState.ringing

    /** The pattern to draw before stopping or snoozing, or null when none is asked. */
    suspend fun pattern(): PatternHash? = readPattern()

    /** Stop or Snooze was chosen: the app no longer opens this screen while the service stops. */
    fun answer() = ringingState.answer()
}

/** A stop or a snooze waiting for the pattern to be drawn. */
private class Challenge(val stored: PatternHash, val action: () -> Unit)

/** Full-screen UI shown (even when locked) while the alarm rings. */
class RingActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContent {
            WakelyTheme {
                val app = applicationContext
                val vm: RingViewModel = viewModel(
                    factory = viewModelFactory {
                        initializer {
                            // Before the first unlock after a reboot, the pattern cannot be read: none is asked.
                            RingViewModel(app.ringingState) {
                                if (app.isUserUnlocked) app.appContainer.settingsRepository.getUnlockPattern() else null
                            }
                        }
                    },
                )
                val ringing by vm.ringing.collectAsStateWithLifecycle()
                LaunchedEffect(ringing) { if (ringing == null) finish() }
                // Back would hide the screen while the alarm keeps ringing: it closes on Stop, Snooze or the timeout.
                // The pattern dialog has its own window, so back still cancels it.
                BackHandler {}
                var challenge by remember { mutableStateOf<Challenge?>(null) }

                // The pattern is asked first when there is one, otherwise the action runs at once.
                fun askThen(action: () -> Unit) {
                    lifecycleScope.launch {
                        val stored = vm.pattern()
                        if (stored == null) action() else challenge = Challenge(stored, action)
                    }
                }
                RingScreen(
                    label = ringing?.label.orEmpty(),
                    eventTime = ringing?.eventTime,
                    snoozeMinutes = ringing?.snoozeMinutes ?: 0,
                    onStop = {
                        askThen {
                            vm.answer()
                            AlarmService.stop(this@RingActivity)
                            finish()
                        }
                    },
                    onSnooze = {
                        askThen {
                            vm.answer()
                            AlarmService.snooze(this@RingActivity)
                            finish()
                        }
                    },
                )
                challenge?.let { pending ->
                    PatternChallengeDialog(
                        stored = pending.stored,
                        onRight = {
                            challenge = null
                            pending.action()
                        },
                        onDismiss = { challenge = null },
                    )
                }
            }
        }
    }

    // The volume keys would silence the alarm without stopping it, around the pattern: they do nothing here.
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean =
        keyCode in VOLUME_KEYS || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean =
        keyCode in VOLUME_KEYS || super.onKeyUp(keyCode, event)

    private companion object {
        val VOLUME_KEYS = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)
    }
}

@Composable
private fun RingScreen(
    label: String,
    eventTime: LocalTime?,
    snoozeMinutes: Int,
    onStop: () -> Unit,
    onSnooze: () -> Unit,
) {
    var now by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalTime.now()
            delay(1_000)
        }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(Format.time(now), style = MaterialTheme.typography.displayLarge)
            val name = label.ifBlank { stringResource(R.string.ring_default_label) }
            val title = if (eventTime != null) {
                stringResource(R.string.at_time, name, Format.time(eventTime))
            } else {
                name
            }
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(64.dp))
            Button(onClick = onStop, modifier = Modifier.fillMaxWidth().height(64.dp)) {
                Text(stringResource(R.string.action_stop), style = MaterialTheme.typography.titleLarge)
            }
            if (snoozeMinutes > 0) {
                Spacer(Modifier.height(16.dp))
                FilledTonalButton(onClick = onSnooze, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text(stringResource(R.string.snooze_for, snoozeMinutes))
                }
            }
        }
    }
}
