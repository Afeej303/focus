package com.example.service

import com.example.data.AllowedAppRuleEntity
import com.example.data.FocusScheduleEntity
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

enum class TimeLockMode {
    OFF,
    PASSWORD,
    NO_EARLY_UNLOCK;

    companion object {
        fun fromNameOrDefault(raw: String?): TimeLockMode =
            entries.firstOrNull { it.name == raw } ?: OFF
    }
}

enum class SettingsProtection {
    TARGETED,
    FULL,
    NONE;

    companion object {
        fun fromNameOrDefault(raw: String?): SettingsProtection =
            entries.firstOrNull { it.name == raw } ?: NONE
    }
}

/**
 * Persisted opt-in Time Lock configuration and password lockout state.
 * All timestamps ([lockedUntilMillis], [lockoutUntilMillis]) are evaluated against
 * the anchor-corrected effective clock so wall-clock tampering cannot bypass Time Lock.
 */
data class TimeLockState(
    val mode: TimeLockMode = TimeLockMode.OFF,
    val lockedUntilMillis: Long = 0L,
    val passwordHashHex: String = "",
    val passwordSaltHex: String = "",
    val passwordIterations: Int = TimeLockEngine.DEFAULT_PBKDF2_ITERATIONS,
    val failedAttempts: Int = 0,
    val lockoutUntilMillis: Long = 0L,
    val settingsProtection: SettingsProtection = SettingsProtection.NONE,
)

sealed class EarlyUnlockResult {
    data class Unlocked(val clearedState: TimeLockState) : EarlyUnlockResult()
    data object NotAllowed : EarlyUnlockResult()
    data class LockedOut(val remainingLockoutMillis: Long) : EarlyUnlockResult()
    data class WrongPassword(
        val updatedState: TimeLockState,
        val attemptsRemainingBeforeLockout: Int,
        val lockoutTriggeredMillis: Long,
    ) : EarlyUnlockResult()
}

sealed class RemoveAdminDecision {
    data class Allowed(val updatedLockState: TimeLockState? = null) : RemoveAdminDecision()
    data class RefusedLocked(
        val remainingLockMillis: Long,
        val requiresPassword: Boolean,
    ) : RemoveAdminDecision()
    data class LockedOut(val remainingLockoutMillis: Long) : RemoveAdminDecision()
    data class WrongPassword(
        val updatedState: TimeLockState,
        val attemptsRemainingBeforeLockout: Int,
        val lockoutTriggeredMillis: Long,
    ) : RemoveAdminDecision()
}

enum class PrayerConfigMutation {
    SELECT_CITY,
    DETECT_LOCATION_GPS,
    SET_CALC_METHOD,
    SET_ASR_MADHAB,
    SET_OFFSET_MINUTES,
}

enum class TimeLockPrerequisiteFailure {
    AUTO_TIME_OFF,
    ACCESSIBILITY_NOT_RUNNING,
    BOTH_MISSING,
    WEB_GUARD_NOT_RUNNING,
}

sealed class TimeLockActivationResult {
    data class Activated(val state: TimeLockState) : TimeLockActivationResult()
    data class AlreadyActive(val remainingLockMillis: Long) : TimeLockActivationResult()
    data class PrerequisitesNotMet(val failure: TimeLockPrerequisiteFailure) : TimeLockActivationResult()
}

/**
 * Pure policy and PBKDF2 cryptography engine for opt-in Time Lock (1–90 days).
 *
 * - Supports either **Password** early unlock (PBKDF2-HMAC-SHA256 with random 16-byte salt
 *   and constant-time verification, plus a 5-attempt exponential 1-hour lockout) or
 *   **No early unlock** (strictly locked until [TimeLockState.lockedUntilMillis]).
 * - While Time Lock is active, tightening changes apply immediately while loosening changes
 *   (turning off App blocking, loosening/removing app rules, adding focus allowlist apps,
 *   or disabling/removing schedules or prayers) are blocked until Time Lock expires or is unlocked.
 */
object TimeLockEngine {

    const val MIN_DURATION_DAYS: Int = 1
    const val MAX_DURATION_DAYS: Int = 90
    const val DAY_MILLIS: Long = 24L * 60L * 60L * 1_000L

    const val MIN_PASSWORD_LENGTH: Int = 4
    const val DEFAULT_PBKDF2_ITERATIONS: Int = 120_000
    const val MAX_ATTEMPTS_BEFORE_LOCKOUT: Int = 5
    const val BASE_LOCKOUT_MILLIS: Long = 60L * 60L * 1_000L // 1 hour
    const val MAX_LOCKOUT_MILLIS: Long = 24L * 60L * 60L * 1_000L // cap at 24 hours

    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16

    fun isActive(state: TimeLockState, effectiveNowMillis: Long): Boolean {
        return state.mode != TimeLockMode.OFF && state.lockedUntilMillis > effectiveNowMillis
    }

    /**
     * Resets an expired Time Lock back to an unlocked default [TimeLockState]
     * (clearing [TimeLockState.settingsProtection] and credentials) once
     * [effectiveNowMillis] reaches or passes [TimeLockState.lockedUntilMillis].
     */
    fun clearIfExpired(state: TimeLockState, effectiveNowMillis: Long): TimeLockState {
        if (state.mode == TimeLockMode.OFF) return state
        return if (isActive(state, effectiveNowMillis)) state else TimeLockState()
    }

    fun remainingLockMillis(state: TimeLockState, effectiveNowMillis: Long): Long {
        if (!isActive(state, effectiveNowMillis)) return 0L
        return (state.lockedUntilMillis - effectiveNowMillis).coerceAtLeast(0L)
    }

    fun isInPasswordLockout(state: TimeLockState, effectiveNowMillis: Long): Boolean {
        return state.lockoutUntilMillis > effectiveNowMillis
    }

    fun remainingLockoutMillis(state: TimeLockState, effectiveNowMillis: Long): Long {
        return (state.lockoutUntilMillis - effectiveNowMillis).coerceAtLeast(0L)
    }

    /**
     * Returns true when a loosening mutation must be blocked by an active Time Lock.
     * Tightening mutations are always allowed immediately.
     */
    fun isChangeBlockedByTimeLock(
        state: TimeLockState,
        isLoosening: Boolean,
        effectiveNowMillis: Long,
    ): Boolean = isLoosening && isActive(state, effectiveNowMillis)

    val APP_PERMISSION_MODES: List<String> = listOf(
        "Unrestricted",
        "Background play",
        "View only",
        "Starred contacts",
    )

    fun nextAppPermissionMode(currentMode: String): String {
        val currentIdx = APP_PERMISSION_MODES.indexOf(currentMode)
        return APP_PERMISSION_MODES[(currentIdx + 1) % APP_PERMISSION_MODES.size]
    }

    private fun permissionModeAllowRank(mode: String, isPermitted: Boolean): Int {
        if (!isPermitted) return 0
        return when (mode) {
            "Blocked" -> 0
            "Starred contacts", "Urgent contacts" -> 1
            "View only", "Navigation only" -> 2
            "Background play" -> 3
            "Unrestricted" -> 4
            else -> 4
        }
    }

    /**
     * Returns true when cycling [rule]'s permission mode would widen what is allowed:
     * either enabling a currently disabled app (`!rule.isPermitted`) or stepping to a
     * less restrictive permission mode (e.g. `"Starred contacts"` -> `"Unrestricted"`).
     */
    fun isAppPermissionModeCycleLoosening(rule: AllowedAppRuleEntity): Boolean {
        if (!rule.isPermitted) return true
        val nextMode = nextAppPermissionMode(rule.permissionMode)
        return permissionModeAllowRank(nextMode, isPermitted = true) >
            permissionModeAllowRank(rule.permissionMode, isPermitted = true)
    }

    /**
     * All prayer timing configuration mutations (city, GPS location, calculation method,
     * Asr madhab, and offset minutes) can shift prayer windows and are treated as loosening.
     */
    fun isPrayerConfigMutationLoosening(mutation: PrayerConfigMutation): Boolean = when (mutation) {
        PrayerConfigMutation.SELECT_CITY,
        PrayerConfigMutation.DETECT_LOCATION_GPS,
        PrayerConfigMutation.SET_CALC_METHOD,
        PrayerConfigMutation.SET_ASR_MADHAB,
        PrayerConfigMutation.SET_OFFSET_MINUTES,
        -> true
    }

    /**
     * Returns true when editing [existing] schedule loosens enforcement:
     * for any enabled schedule, disabling it, changing its start time (`hour24` or `minute`),
     * shortening its duration, or removing any scheduled day counts as loosening.
     */
    fun isScheduleEditLoosening(
        existing: FocusScheduleEntity,
        nextHour24: Int,
        nextMinute: Int,
        nextDurationMinutes: Int,
        nextDaysMask: String,
        nextIsEnabled: Boolean,
    ): Boolean {
        if (!existing.isEnabled) return false
        val cleanHour = nextHour24.coerceIn(0, 23)
        val cleanMinute = nextMinute.coerceIn(0, 59)
        val cleanDuration = nextDurationMinutes.coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES)
        val existingDays = existing.daysMask.split(",").filter { it.isNotBlank() }.toSet()
        val nextDays = nextDaysMask.split(",").filter { it.isNotBlank() }.toSet()
        return !nextIsEnabled ||
            cleanHour != existing.hour24 ||
            cleanMinute != existing.minute ||
            cleanDuration < existing.durationMinutes ||
            !nextDays.containsAll(existingDays)
    }

    /**
     * Validates prerequisites required to create a new Time Lock:
     * `Settings.Global.AUTO_TIME` and the running Accessibility Guard service must always be active,
     * and [SettingsProtection.TARGETED] additionally requires the running [WebGuardService].
     */
    fun checkActivationPrerequisites(
        autoTimeEnabled: Boolean,
        accessibilityRunning: Boolean,
        settingsProtection: SettingsProtection = SettingsProtection.TARGETED,
        webGuardRunning: Boolean = true,
    ): TimeLockPrerequisiteFailure? = when {
        !autoTimeEnabled && !accessibilityRunning -> TimeLockPrerequisiteFailure.BOTH_MISSING
        !autoTimeEnabled -> TimeLockPrerequisiteFailure.AUTO_TIME_OFF
        !accessibilityRunning -> TimeLockPrerequisiteFailure.ACCESSIBILITY_NOT_RUNNING
        settingsProtection == SettingsProtection.TARGETED && !webGuardRunning ->
            TimeLockPrerequisiteFailure.WEB_GUARD_NOT_RUNNING
        else -> null
    }

    /**
     * Evaluates activating a new No-Early-Unlock Time Lock, refusing if a lock is already active
     * or if required prerequisites (AUTO_TIME, Accessibility Guard, and Website Guard when
     * [settingsProtection] is [SettingsProtection.TARGETED]) are not met.
     */
    fun evaluateNoEarlyUnlockActivation(
        current: TimeLockState,
        durationDays: Int,
        effectiveNowMillis: Long,
        autoTimeEnabled: Boolean,
        accessibilityRunning: Boolean,
        settingsProtection: SettingsProtection = SettingsProtection.TARGETED,
        webGuardRunning: Boolean = true,
    ): TimeLockActivationResult {
        if (isActive(current, effectiveNowMillis)) {
            return TimeLockActivationResult.AlreadyActive(
                remainingLockMillis = remainingLockMillis(current, effectiveNowMillis),
            )
        }
        val prereqFailure = checkActivationPrerequisites(
            autoTimeEnabled = autoTimeEnabled,
            accessibilityRunning = accessibilityRunning,
            settingsProtection = settingsProtection,
            webGuardRunning = webGuardRunning,
        )
        if (prereqFailure != null) {
            return TimeLockActivationResult.PrerequisitesNotMet(prereqFailure)
        }
        return TimeLockActivationResult.Activated(
            state = createNoEarlyUnlockLock(
                durationDays = durationDays,
                effectiveNowMillis = effectiveNowMillis,
                settingsProtection = settingsProtection,
            ),
        )
    }

    /**
     * Evaluates activating a new Password Time Lock, refusing if a lock is already active
     * or if required prerequisites (AUTO_TIME, Accessibility Guard, and Website Guard when
     * [settingsProtection] is [SettingsProtection.TARGETED]) are not met.
     */
    fun evaluatePasswordActivation(
        current: TimeLockState,
        durationDays: Int,
        password: String,
        effectiveNowMillis: Long,
        autoTimeEnabled: Boolean,
        accessibilityRunning: Boolean,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        settingsProtection: SettingsProtection = SettingsProtection.TARGETED,
        webGuardRunning: Boolean = true,
    ): TimeLockActivationResult {
        if (isActive(current, effectiveNowMillis)) {
            return TimeLockActivationResult.AlreadyActive(
                remainingLockMillis = remainingLockMillis(current, effectiveNowMillis),
            )
        }
        val prereqFailure = checkActivationPrerequisites(
            autoTimeEnabled = autoTimeEnabled,
            accessibilityRunning = accessibilityRunning,
            settingsProtection = settingsProtection,
            webGuardRunning = webGuardRunning,
        )
        if (prereqFailure != null) {
            return TimeLockActivationResult.PrerequisitesNotMet(prereqFailure)
        }
        return TimeLockActivationResult.Activated(
            state = createPasswordLock(
                durationDays = durationDays,
                password = password,
                effectiveNowMillis = effectiveNowMillis,
                iterations = iterations,
                settingsProtection = settingsProtection,
            ),
        )
    }

    /**
     * Attempts to activate a new No-Early-Unlock Time Lock. Refuses (returns null) if a
     * Time Lock is already active or if required prerequisites are not met.
     */
    fun tryActivateNoEarlyUnlockLock(
        current: TimeLockState,
        durationDays: Int,
        effectiveNowMillis: Long,
        autoTimeEnabled: Boolean = true,
        accessibilityRunning: Boolean = true,
        settingsProtection: SettingsProtection = SettingsProtection.TARGETED,
        webGuardRunning: Boolean = true,
    ): TimeLockState? {
        return when (
            val result = evaluateNoEarlyUnlockActivation(
                current = current,
                durationDays = durationDays,
                effectiveNowMillis = effectiveNowMillis,
                autoTimeEnabled = autoTimeEnabled,
                accessibilityRunning = accessibilityRunning,
                settingsProtection = settingsProtection,
                webGuardRunning = webGuardRunning,
            )
        ) {
            is TimeLockActivationResult.Activated -> result.state
            else -> null
        }
    }

    /**
     * Attempts to activate a new Password Time Lock. Refuses (returns null) if a
     * Time Lock is already active or if required prerequisites are not met.
     */
    fun tryActivatePasswordLock(
        current: TimeLockState,
        durationDays: Int,
        password: String,
        effectiveNowMillis: Long,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        autoTimeEnabled: Boolean = true,
        accessibilityRunning: Boolean = true,
        settingsProtection: SettingsProtection = SettingsProtection.TARGETED,
        webGuardRunning: Boolean = true,
    ): TimeLockState? {
        return when (
            val result = evaluatePasswordActivation(
                current = current,
                durationDays = durationDays,
                password = password,
                effectiveNowMillis = effectiveNowMillis,
                autoTimeEnabled = autoTimeEnabled,
                accessibilityRunning = accessibilityRunning,
                iterations = iterations,
                settingsProtection = settingsProtection,
                webGuardRunning = webGuardRunning,
            )
        ) {
            is TimeLockActivationResult.Activated -> result.state
            else -> null
        }
    }

    fun createNoEarlyUnlockLock(
        durationDays: Int,
        effectiveNowMillis: Long,
        settingsProtection: SettingsProtection = SettingsProtection.TARGETED,
    ): TimeLockState {
        val cleanDays = durationDays.coerceIn(MIN_DURATION_DAYS, MAX_DURATION_DAYS)
        return TimeLockState(
            mode = TimeLockMode.NO_EARLY_UNLOCK,
            lockedUntilMillis = effectiveNowMillis + cleanDays * DAY_MILLIS,
            settingsProtection = settingsProtection,
        )
    }

    fun createPasswordLock(
        durationDays: Int,
        password: String,
        effectiveNowMillis: Long,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        settingsProtection: SettingsProtection = SettingsProtection.TARGETED,
    ): TimeLockState {
        require(password.length >= MIN_PASSWORD_LENGTH) {
            "Password must be at least $MIN_PASSWORD_LENGTH characters."
        }
        val cleanDays = durationDays.coerceIn(MIN_DURATION_DAYS, MAX_DURATION_DAYS)
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val hash = derivePbkdf2Hash(password, salt, iterations)
        return TimeLockState(
            mode = TimeLockMode.PASSWORD,
            lockedUntilMillis = effectiveNowMillis + cleanDays * DAY_MILLIS,
            passwordHashHex = bytesToHex(hash),
            passwordSaltHex = bytesToHex(salt),
            passwordIterations = iterations,
            failedAttempts = 0,
            lockoutUntilMillis = 0L,
            settingsProtection = settingsProtection,
        )
    }

    /**
     * Extends an already-active Time Lock (tightening is always permitted), clamped so total
     * remaining duration never exceeds [MAX_DURATION_DAYS] from [effectiveNowMillis].
     */
    fun extendLock(
        current: TimeLockState,
        additionalDays: Int,
        effectiveNowMillis: Long,
    ): TimeLockState {
        if (!isActive(current, effectiveNowMillis)) return current
        val add = additionalDays.coerceAtLeast(1)
        val maxUntil = effectiveNowMillis + MAX_DURATION_DAYS * DAY_MILLIS
        val nextUntil = (current.lockedUntilMillis + add * DAY_MILLIS).coerceAtMost(maxUntil)
        return current.copy(lockedUntilMillis = nextUntil)
    }

    /**
     * Evaluates an early-unlock attempt against [state] using the anchor-corrected clock.
     *
     * - [TimeLockMode.NO_EARLY_UNLOCK]: always returns [EarlyUnlockResult.NotAllowed].
     * - [TimeLockMode.PASSWORD]: checks active lockout first, then verifies PBKDF2-HMAC-SHA256
     *   in constant time. Failures 1–4 increment [TimeLockState.failedAttempts]; failure 5
     *   triggers a 1-hour lockout, and each subsequent failed attempt after lockout expires
     *   doubles the lockout duration (1h -> 2h -> 4h -> 8h -> 16h -> 24h cap).
     */
    fun attemptEarlyUnlock(
        state: TimeLockState,
        candidatePassword: String,
        effectiveNowMillis: Long,
    ): EarlyUnlockResult {
        if (!isActive(state, effectiveNowMillis)) {
            return EarlyUnlockResult.Unlocked(TimeLockState())
        }
        if (state.mode == TimeLockMode.NO_EARLY_UNLOCK) {
            return EarlyUnlockResult.NotAllowed
        }
        if (isInPasswordLockout(state, effectiveNowMillis)) {
            return EarlyUnlockResult.LockedOut(
                remainingLockoutMillis = remainingLockoutMillis(state, effectiveNowMillis),
            )
        }

        val matches = verifyPassword(
            candidatePassword = candidatePassword,
            expectedHashHex = state.passwordHashHex,
            saltHex = state.passwordSaltHex,
            iterations = state.passwordIterations,
        )
        if (matches) {
            return EarlyUnlockResult.Unlocked(TimeLockState())
        }

        val nextFailed = state.failedAttempts + 1
        return if (nextFailed >= MAX_ATTEMPTS_BEFORE_LOCKOUT) {
            val exponent = (nextFailed - MAX_ATTEMPTS_BEFORE_LOCKOUT).coerceAtMost(6)
            val lockoutDuration = (BASE_LOCKOUT_MILLIS shl exponent).coerceAtMost(MAX_LOCKOUT_MILLIS)
            val updated = state.copy(
                failedAttempts = nextFailed,
                lockoutUntilMillis = effectiveNowMillis + lockoutDuration,
            )
            EarlyUnlockResult.WrongPassword(
                updatedState = updated,
                attemptsRemainingBeforeLockout = 0,
                lockoutTriggeredMillis = lockoutDuration,
            )
        } else {
            val updated = state.copy(failedAttempts = nextFailed)
            EarlyUnlockResult.WrongPassword(
                updatedState = updated,
                attemptsRemainingBeforeLockout = MAX_ATTEMPTS_BEFORE_LOCKOUT - nextFailed,
                lockoutTriggeredMillis = 0L,
            )
        }
    }

    /**
     * Evaluates whether `DevicePolicyManager.removeActiveAdmin` is allowed:
     * - If no Time Lock is active: [RemoveAdminDecision.Allowed].
     * - If Time Lock is active in [TimeLockMode.NO_EARLY_UNLOCK]: [RemoveAdminDecision.RefusedLocked].
     * - If Time Lock is active in [TimeLockMode.PASSWORD]:
     *   - Without [candidatePassword]: [RemoveAdminDecision.RefusedLocked] with `requiresPassword = true`.
     *   - With valid password (when not locked out): [RemoveAdminDecision.Allowed] (keeps Time Lock active
     *     while resetting failed password attempts).
     *   - With wrong password: increments failures and applies the same 5-attempt exponential lockout.
     */
    fun evaluateRemoveActiveAdmin(
        state: TimeLockState,
        effectiveNowMillis: Long,
        candidatePassword: String? = null,
    ): RemoveAdminDecision {
        if (!isActive(state, effectiveNowMillis)) {
            return RemoveAdminDecision.Allowed()
        }
        val remainingLock = remainingLockMillis(state, effectiveNowMillis)
        if (state.mode == TimeLockMode.NO_EARLY_UNLOCK) {
            return RemoveAdminDecision.RefusedLocked(
                remainingLockMillis = remainingLock,
                requiresPassword = false,
            )
        }
        if (candidatePassword == null) {
            return RemoveAdminDecision.RefusedLocked(
                remainingLockMillis = remainingLock,
                requiresPassword = true,
            )
        }
        if (isInPasswordLockout(state, effectiveNowMillis)) {
            return RemoveAdminDecision.LockedOut(
                remainingLockoutMillis = remainingLockoutMillis(state, effectiveNowMillis),
            )
        }

        val matches = verifyPassword(
            candidatePassword = candidatePassword,
            expectedHashHex = state.passwordHashHex,
            saltHex = state.passwordSaltHex,
            iterations = state.passwordIterations,
        )
        if (matches) {
            return RemoveAdminDecision.Allowed(
                updatedLockState = state.copy(
                    failedAttempts = 0,
                    lockoutUntilMillis = 0L,
                ),
            )
        }

        val nextFailed = state.failedAttempts + 1
        return if (nextFailed >= MAX_ATTEMPTS_BEFORE_LOCKOUT) {
            val exponent = (nextFailed - MAX_ATTEMPTS_BEFORE_LOCKOUT).coerceAtMost(6)
            val lockoutDuration = (BASE_LOCKOUT_MILLIS shl exponent).coerceAtMost(MAX_LOCKOUT_MILLIS)
            val updated = state.copy(
                failedAttempts = nextFailed,
                lockoutUntilMillis = effectiveNowMillis + lockoutDuration,
            )
            RemoveAdminDecision.WrongPassword(
                updatedState = updated,
                attemptsRemainingBeforeLockout = 0,
                lockoutTriggeredMillis = lockoutDuration,
            )
        } else {
            val updated = state.copy(failedAttempts = nextFailed)
            RemoveAdminDecision.WrongPassword(
                updatedState = updated,
                attemptsRemainingBeforeLockout = MAX_ATTEMPTS_BEFORE_LOCKOUT - nextFailed,
                lockoutTriggeredMillis = 0L,
            )
        }
    }

    internal fun verifyPassword(
        candidatePassword: String,
        expectedHashHex: String,
        saltHex: String,
        iterations: Int,
    ): Boolean {
        if (expectedHashHex.isBlank() || saltHex.isBlank() || iterations <= 0) return false
        val salt = hexToBytes(saltHex) ?: return false
        val expected = hexToBytes(expectedHashHex) ?: return false
        val actual = derivePbkdf2Hash(candidatePassword, salt, iterations)
        return MessageDigest.isEqual(expected, actual)
    }

    private fun derivePbkdf2Hash(
        password: String,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = digits[v ushr 4]
            chars[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(chars)
    }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun formatDurationRemaining(remainingMillis: Long): String {
        val safe = remainingMillis.coerceAtLeast(0L)
        val totalMinutes = ((safe + 59_999L) / 60_000L).toInt()
        val days = totalMinutes / (24 * 60)
        val hours = (totalMinutes % (24 * 60)) / 60
        val minutes = totalMinutes % 60
        return when {
            days > 0 && hours > 0 -> "${days}d ${hours}h"
            days > 0 -> "${days}d"
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0 -> "${hours}h"
            minutes > 0 -> "${minutes}m"
            else -> "<1m"
        }
    }
}
