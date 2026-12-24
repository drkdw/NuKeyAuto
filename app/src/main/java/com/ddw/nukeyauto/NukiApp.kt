package com.ddw.nukeyauto

import android.app.Application
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate
import com.ddw.nukeyauto.data.PrefKeys
import com.ddw.nukeyauto.data.safeBoolean
import com.ddw.nukeyauto.data.safeString
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class NukiApp : Application() {

    @Inject lateinit var prefs: SharedPreferences

    override fun onCreate() {
        super.onCreate()
        applyStoredTheme(prefs)
        // Android 12+ Material You dynamic color, no-op on older versions. The precondition
        // is checked for every new activity, so the setting applies without an app restart.
        DynamicColors.applyToActivitiesIfAvailable(
            this,
            DynamicColorsOptions.Builder()
                .setPrecondition { _, _ -> prefs.safeBoolean(PrefKeys.DYNAMIC_COLORS, PrefKeys.DYNAMIC_COLORS_DEFAULT) }
                .build()
        )
    }

    companion object {
        /** Follows the system when nothing is stored. Rebuilds open screens only if the theme differs. */
        fun applyStoredTheme(prefs: SharedPreferences) = AppCompatDelegate.setDefaultNightMode(
            when (prefs.safeString(PrefKeys.THEME, PrefKeys.THEME_SYSTEM)) {
                PrefKeys.THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                PrefKeys.THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )
    }
}
