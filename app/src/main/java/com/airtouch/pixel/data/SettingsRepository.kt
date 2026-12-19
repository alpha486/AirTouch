package com.airtouch.pixel.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.airtouch.pixel.tracking.AirTouchSettings
import com.airtouch.pixel.tracking.CalibrationProfile
import com.airtouch.pixel.tracking.TrackingMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.airTouchDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "airtouch_settings_v3"
)

/**
 * Gestisce il salvataggio locale dei parametri di tracking e calibrazione.
 * I valori predefiniti riflettono l'ultima taratura del simulatore AirTouch Studio.
 */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val TRACKING_MODE = stringPreferencesKey("tracking_mode")
        val SENSITIVITY = floatPreferencesKey("sensitivity")
        val MAGNET_RADIUS_DP = floatPreferencesKey("magnet_radius_dp")
        val DWELL_TIME_MS = longPreferencesKey("dwell_time_ms")
        val MIN_CUTOFF = floatPreferencesKey("one_euro_min_cutoff")
        val BETA = floatPreferencesKey("one_euro_beta")
        val CAL_SCALE_X = floatPreferencesKey("cal_scale_x")
        val CAL_SCALE_Y = floatPreferencesKey("cal_scale_y")
        val CAL_OFFSET_X = floatPreferencesKey("cal_offset_x")
        val CAL_OFFSET_Y = floatPreferencesKey("cal_offset_y")
        val CAL_MEAN_ERROR = floatPreferencesKey("cal_mean_error")
    }

    val settingsFlow: Flow<AirTouchSettings> = context.airTouchDataStore.data.map { prefs ->
        val modeName = prefs[Keys.TRACKING_MODE] ?: DEFAULT_MODE.name
        val mode = runCatching { TrackingMode.valueOf(modeName) }.getOrDefault(DEFAULT_MODE)

        AirTouchSettings(
            mode = mode,
            sensitivity = prefs[Keys.SENSITIVITY] ?: DEFAULT_SENSITIVITY,
            magnetRadiusDp = prefs[Keys.MAGNET_RADIUS_DP] ?: DEFAULT_MAGNET_RADIUS_DP,
            dwellTimeMs = prefs[Keys.DWELL_TIME_MS] ?: DEFAULT_DWELL_TIME_MS,
            minCutoff = prefs[Keys.MIN_CUTOFF] ?: DEFAULT_MIN_CUTOFF,
            beta = prefs[Keys.BETA] ?: DEFAULT_BETA,
            calibration = CalibrationProfile(
                scaleX = prefs[Keys.CAL_SCALE_X] ?: DEFAULT_CAL_SCALE_X,
                scaleY = prefs[Keys.CAL_SCALE_Y] ?: DEFAULT_CAL_SCALE_Y,
                offsetX = prefs[Keys.CAL_OFFSET_X] ?: DEFAULT_CAL_OFFSET_X,
                offsetY = prefs[Keys.CAL_OFFSET_Y] ?: DEFAULT_CAL_OFFSET_Y,
                meanError = prefs[Keys.CAL_MEAN_ERROR] ?: 0f
            )
        )
    }

    suspend fun saveSettings(settings: AirTouchSettings) {
        context.airTouchDataStore.edit { prefs ->
            prefs[Keys.TRACKING_MODE] = settings.mode.name
            prefs[Keys.SENSITIVITY] = settings.sensitivity
            prefs[Keys.MAGNET_RADIUS_DP] = settings.magnetRadiusDp
            prefs[Keys.DWELL_TIME_MS] = settings.dwellTimeMs
            prefs[Keys.MIN_CUTOFF] = settings.minCutoff
            prefs[Keys.BETA] = settings.beta
            prefs[Keys.CAL_SCALE_X] = settings.calibration.scaleX
            prefs[Keys.CAL_SCALE_Y] = settings.calibration.scaleY
            prefs[Keys.CAL_OFFSET_X] = settings.calibration.offsetX
            prefs[Keys.CAL_OFFSET_Y] = settings.calibration.offsetY
            prefs[Keys.CAL_MEAN_ERROR] = settings.calibration.meanError
        }
    }

    suspend fun saveCalibration(profile: CalibrationProfile) {
        context.airTouchDataStore.edit { prefs ->
            prefs[Keys.CAL_SCALE_X] = profile.scaleX
            prefs[Keys.CAL_SCALE_Y] = profile.scaleY
            prefs[Keys.CAL_OFFSET_X] = profile.offsetX
            prefs[Keys.CAL_OFFSET_Y] = profile.offsetY
            prefs[Keys.CAL_MEAN_ERROR] = profile.meanError
        }
    }

    companion object {
        // Default sincronizzati con il simulatore web
        val DEFAULT_MODE: TrackingMode = TrackingMode.HANDS
        const val DEFAULT_SENSITIVITY: Float = 1.15f
        const val DEFAULT_MAGNET_RADIUS_DP: Float = 32f
        const val DEFAULT_DWELL_TIME_MS: Long = 900L
        const val DEFAULT_MIN_CUTOFF: Float = 1.15f
        const val DEFAULT_BETA: Float = 0.032f
        const val DEFAULT_CAL_SCALE_X: Float = 1.000f
        const val DEFAULT_CAL_SCALE_Y: Float = 1.000f
        const val DEFAULT_CAL_OFFSET_X: Float = 0.000f
        const val DEFAULT_CAL_OFFSET_Y: Float = 0.000f
    }
}
