@file:Suppress("ForbiddenImport")

package com.clibeats.playback

import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.notification.Condition
import android.service.notification.ZenPolicy
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.clibeats.MainActivity
import com.clibeats.data.preferences.AppPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Silences notification sounds (WhatsApp, messaging, social alerts) while music is playing without
 * blocking phone calls, repeat callers, alarms, or media playback.
 *
 * Uses [AutomaticZenRule] + [ZenPolicy] on Android 10+ (including Android 15 / targetSdk 35) so the
 * user's own global Do Not Disturb settings are never overwritten, and falls back to restoring
 * [NotificationManager.Policy] on Android 8–9.
 */
@Singleton
class PlaybackDndController
    @Inject
    constructor(
        private val player: ExoPlayer,
        private val preferences: AppPreferences,
        @ApplicationContext private val context: Context,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val notificationManager: NotificationManager? =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

        @Volatile private var enabled = false

        @Volatile private var active = false
        private var zenRuleId: String? = null
        private var legacyPreviousFilter: Int? = null
        private var legacyPreviousPolicy: NotificationManager.Policy? = null

        init {
            scope.launch {
                preferences.playbackDnd.distinctUntilChanged().collect { on ->
                    enabled = on
                    sync()
                }
            }
            player.addListener(
                object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        sync()
                    }
                },
            )
        }

        fun hasPolicyAccess(): Boolean = notificationManager?.isNotificationPolicyAccessGranted == true

        fun policyAccessIntent(): Intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)

        /** Re-evaluates DND state (e.g. right after the user returns from DND access settings). */
        fun sync() {
            val shouldBeActive = enabled && player.isPlaying && hasPolicyAccess()
            if (shouldBeActive) {
                activate()
            } else {
                deactivate()
            }
        }

        fun activate() {
            val nm = notificationManager ?: return
            if (!nm.isNotificationPolicyAccessGranted || active) return
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setZenRuleActive(nm, true)
                } else {
                    activateLegacy(nm)
                }
                active = true
            }.onFailure { error ->
                Log.w(TAG, "Failed to activate playback DND: ${error.message}")
            }
        }

        fun deactivate() {
            val nm = notificationManager ?: return
            if (!nm.isNotificationPolicyAccessGranted) {
                active = false
                return
            }
            if (active || zenRuleId != null) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        setZenRuleActive(nm, false)
                    } else {
                        deactivateLegacy(nm)
                    }
                }.onFailure { error ->
                    Log.w(TAG, "Failed to deactivate playback DND: ${error.message}")
                }
            }
            active = false
        }

        @RequiresApi(Build.VERSION_CODES.Q)
        private fun setZenRuleActive(
            nm: NotificationManager,
            enable: Boolean,
        ) {
            val id = ensureZenRule(nm) ?: return
            val state = if (enable) Condition.STATE_TRUE else Condition.STATE_FALSE
            val summary = if (enable) "Silencing notifications during music playback" else "Playback paused"
            nm.setAutomaticZenRuleState(id, Condition(CONDITION_URI, summary, state))
        }

        @RequiresApi(Build.VERSION_CODES.Q)
        private fun ensureZenRule(nm: NotificationManager): String? {
            val existing =
                zenRuleId?.takeIf { nm.getAutomaticZenRule(it) != null }
                    ?: nm.automaticZenRules
                        .entries
                        .firstOrNull { (_, rule) -> rule.conditionId == CONDITION_URI }
                        ?.key
            val rule = buildZenRule()
            return if (existing != null) {
                nm.updateAutomaticZenRule(existing, rule)
                zenRuleId = existing
                existing
            } else {
                nm.addAutomaticZenRule(rule)?.also { zenRuleId = it }
            }
        }

        @RequiresApi(Build.VERSION_CODES.Q)
        private fun buildZenRule(): AutomaticZenRule {
            val policyBuilder =
                ZenPolicy.Builder()
                    .allowCalls(ZenPolicy.PEOPLE_TYPE_ANYONE)
                    .allowRepeatCallers(true)
                    .allowAlarms(true)
                    .allowMedia(true)
                    .allowMessages(ZenPolicy.PEOPLE_TYPE_NONE)
                    .allowEvents(false)
                    .allowReminders(false)
                    .allowSystem(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                policyBuilder.allowConversations(ZenPolicy.CONVERSATION_SENDERS_NONE)
            }
            val policy = policyBuilder.build()
            val configActivity = ComponentName(context, MainActivity::class.java)
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                AutomaticZenRule.Builder(RULE_NAME, CONDITION_URI)
                    .setConfigurationActivity(configActivity)
                    .setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                    .setZenPolicy(policy)
                    .setTriggerDescription("While playing music in CLIBeats")
                    .setType(AutomaticZenRule.TYPE_OTHER)
                    .setManualInvocationAllowed(true)
                    .setEnabled(true)
                    .build()
            } else {
                @Suppress("DEPRECATION")
                AutomaticZenRule(
                    RULE_NAME,
                    null,
                    configActivity,
                    CONDITION_URI,
                    policy,
                    NotificationManager.INTERRUPTION_FILTER_PRIORITY,
                    true,
                )
            }
        }

        private fun activateLegacy(nm: NotificationManager) {
            if (legacyPreviousFilter == null) {
                legacyPreviousFilter = nm.currentInterruptionFilter
                legacyPreviousPolicy = nm.notificationPolicy
            }
            val categories =
                NotificationManager.Policy.PRIORITY_CATEGORY_CALLS or
                    NotificationManager.Policy.PRIORITY_CATEGORY_REPEAT_CALLERS or
                    NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS or
                    NotificationManager.Policy.PRIORITY_CATEGORY_MEDIA
            nm.setNotificationPolicy(
                NotificationManager.Policy(
                    categories,
                    NotificationManager.Policy.PRIORITY_SENDERS_ANY,
                    NotificationManager.Policy.PRIORITY_SENDERS_STARRED,
                ),
            )
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        }

        private fun deactivateLegacy(nm: NotificationManager) {
            legacyPreviousPolicy?.let { nm.setNotificationPolicy(it) }
            legacyPreviousFilter?.let { nm.setInterruptionFilter(it) }
            legacyPreviousPolicy = null
            legacyPreviousFilter = null
        }

        companion object {
            private const val TAG = "PlaybackDnd"
            private const val RULE_NAME = "CLIBeats Playback"
            private val CONDITION_URI: Uri = Uri.parse("condition://com.clibeats/playback_dnd")
        }
    }
