package dev.ryuya.raincompat

import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.color.DynamicColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import dev.ryuya.raincompat.CacheCoordinator.Action

class MainActivity : AppCompatActivity() {
    private val coordinator = CacheCoordinator.shared
    private val settings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "state" || key == "enabled") refreshState()
    }
    private val observer: () -> Unit = {
        refreshState()
        coordinator.takeCompletion()?.let(::showCompletion)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (isMaterialYouEnabled(this)) DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        insertMaterialYouCard(findViewById(R.id.licenses))
        if (resources.configuration.screenWidthDp >= 680) {
            val body = findViewById<ScrollView>(R.id.scroll).getChildAt(0)
            body.layoutParams = body.layoutParams.apply {
                width = (640 * resources.displayMetrics.density).toInt()
            }
        }
        findViewById<View>(R.id.root).setOnApplyWindowInsetsListener { view, insets ->
            val bars =
                insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        findViewById<MaterialSwitch>(R.id.enabled_switch).apply {
            setOnClickListener {
                coordinator.start(applicationContext, if (isChecked) Action.ENABLE else Action.RESTORE)
            }
        }
        findViewById<View>(R.id.diagnostics).setOnClickListener {
            coordinator.start(applicationContext, Action.DIAGNOSTICS)
        }
        findViewById<View>(R.id.reset_guard).setOnClickListener {
            coordinator.start(applicationContext, Action.RESET)
        }
        findViewById<View>(R.id.licenses).setOnClickListener {
            startActivity(android.content.Intent(this, LicensesActivity::class.java))
        }
        findViewById<TextView>(R.id.version).text =
            getString(R.string.version, BuildConfig.VERSION_NAME)
    }

    override fun onResume() {
        super.onResume()
        settings.registerOnSharedPreferenceChangeListener(settingsListener)
        coordinator.syncIfNeeded(applicationContext)
        coordinator.observe(observer)
    }

    override fun onPause() {
        coordinator.detach(observer)
        settings.unregisterOnSharedPreferenceChangeListener(settingsListener)
        super.onPause()
    }

    private fun refreshState() {
        val supported = CacheInstaller.isSupportedProfile()
        val active = coordinator.active
        val available = supported && active == null
        val enabled = settings.getBoolean("enabled", false)
        findViewById<MaterialSwitch>(R.id.enabled_switch).apply {
            isEnabled = available
            isChecked = when (active) {
                Action.ENABLE -> true
                Action.RESTORE -> false
                else -> enabled
            }
        }
        findViewById<View>(R.id.diagnostics).isEnabled = available
        findViewById<View>(R.id.reset_guard).isEnabled = available
        val state = settings.getString("state", null)
        val label = when {
            !supported -> R.string.status_profile_unsupported
            state == "blocked" -> R.string.status_blocked
            !enabled -> R.string.config_off
            state == "ready" -> R.string.status_ready
            state == "unsupported" -> R.string.status_unsupported
            state == "setup_failed" -> R.string.status_setup_failed
            state == "repaired" -> R.string.status_repaired
            state == "retry_failed" -> R.string.status_retry_failed
            else -> R.string.config_on
        }
        findViewById<TextView>(R.id.state).setText(label)
    }

    private fun showCompletion(completion: CacheCoordinator.Completion) {
        if (isFinishing || isDestroyed) return
        val (action, result) = completion
        val dialog = MaterialAlertDialogBuilder(this).setPositiveButton(R.string.close, null)
        val error = result.exceptionOrNull()
        val value = result.getOrNull()
        when {
            action == Action.DIAGNOSTICS -> {
                dialog.setTitle(R.string.status_title)
                val padding = (24 * resources.displayMetrics.density).toInt()
                dialog.setView(ScrollView(dialog.context).apply {
                    addView(TextView(context).apply {
                        text = value?.diagnostics?.takeIf(String::isNotBlank)
                            ?: getString(R.string.diagnostics_unavailable)
                        setTextIsSelectable(true)
                        textSize = 14f
                        setPaddingRelative(padding, padding / 2, padding, padding / 2)
                    })
                })
            }
            error != null -> {
                dialog.setTitle(when (action) {
                    Action.RESET -> R.string.guard_reset_failed
                    Action.SYNC -> R.string.sync_failed
                    else -> R.string.operation_failed
                })
                dialog.setMessage(error.message?.takeIf(String::isNotBlank) ?: error.javaClass.simpleName)
                if (action == Action.SYNC) {
                    dialog.setNegativeButton(R.string.retry) { _, _ ->
                        coordinator.start(applicationContext, Action.SYNC)
                    }
                }
            }
            action == Action.RESET -> dialog.setMessage(
                if (value?.reset == CacheInstaller.GuardReset.CONFIRMED) R.string.guard_reset_done
                else R.string.guard_reset_pending,
            )
            action == Action.SYNC -> return
            else -> dialog.setMessage(R.string.applied)
        }
        dialog.show().findViewById<TextView>(android.R.id.message)?.apply {
            setTextIsSelectable(true)
            setLineSpacing(4 * resources.displayMetrics.density, 1f)
        }
    }
}
