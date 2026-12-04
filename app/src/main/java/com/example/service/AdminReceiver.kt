package com.example.service

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.example.R

/**
 * Minimal Device Admin receiver used solely for uninstall protection while a Time Lock
 * is active (`res/xml/device_admin.xml` declares only `<limit-password />`).
 */
class AdminReceiver : DeviceAdminReceiver() {

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        return context.getString(R.string.device_admin_disable_warning)
    }

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        FocusSessionController.refreshDeviceAdminStatus(context)
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        FocusSessionController.refreshDeviceAdminStatus(context)
    }

    companion object {
        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, AdminReceiver::class.java)

        fun isAdminActive(context: Context): Boolean = runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                ?: return false
            dpm.isAdminActive(componentName(context))
        }.getOrDefault(false)

        fun buildEnableAdminIntent(context: Context): Intent {
            return Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, componentName(context))
                putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    context.getString(R.string.device_admin_add_explanation),
                )
            }
        }

        /**
         * Removes active Device Admin only if [TimeLockEngine.evaluateRemoveActiveAdmin] allows it.
         * Never invokes [DevicePolicyManager.removeActiveAdmin] while refused by Time Lock.
         */
        fun removeActiveAdminIfAllowed(
            timeLockState: TimeLockState,
            effectiveNowMillis: Long,
            candidatePassword: String? = null,
            performRemoveAdmin: () -> Unit,
        ): RemoveAdminDecision {
            val decision = TimeLockEngine.evaluateRemoveActiveAdmin(
                state = timeLockState,
                effectiveNowMillis = effectiveNowMillis,
                candidatePassword = candidatePassword,
            )
            if (decision is RemoveAdminDecision.Allowed) {
                performRemoveAdmin()
            }
            return decision
        }

        fun removeActiveAdmin(context: Context): Boolean = runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                ?: return false
            val component = componentName(context)
            if (dpm.isAdminActive(component)) {
                dpm.removeActiveAdmin(component)
            }
            true
        }.getOrDefault(false)
    }
}
