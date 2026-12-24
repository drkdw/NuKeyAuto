package com.ddw.nukeyauto

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.os.LocaleListCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ddw.nukeyauto.billing.BillingHelper
import com.ddw.nukeyauto.data.PrefKeys
import com.ddw.nukeyauto.data.repo.NukiRepository
import com.ddw.nukeyauto.data.safeBoolean
import com.ddw.nukeyauto.data.safeInt
import com.ddw.nukeyauto.data.safeString
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class SettingsActivity : AppCompatActivity() {

    @Inject lateinit var prefs: SharedPreferences
    @Inject lateinit var repository: NukiRepository

    private var billingHelper: BillingHelper? = null

    /** Language tags matching the dropdown items order. */
    private val langTags = arrayOf("en", "nl")

    /** Theme values matching the dropdown items order. */
    private val themeValues = arrayOf(
        PrefKeys.THEME_SYSTEM,
        PrefKeys.THEME_LIGHT,
        PrefKeys.THEME_DARK
    )

    // Dropdown selections by index: labels change with the language, indexes do not
    private var selectedLang = 0
    private var selectedTheme = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        applyStoredTheme()
        setContentView(R.layout.activity_settings)

        // Handle window insets for edge-to-edge display
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { view, insets ->
            // Include the keyboard, or it covers the lower half of the form and the Save button
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbarSettings)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val etToken = findViewById<TextInputEditText>(R.id.etToken)
        val etId = findViewById<TextInputEditText>(R.id.etId)
        val tilToken = findViewById<TextInputLayout>(R.id.tilToken)
        val tilId = findViewById<TextInputLayout>(R.id.tilId)
        val btnSave = findViewById<MaterialButton>(R.id.btnSave)
        val actvLanguage = findViewById<AutoCompleteTextView>(R.id.actvLanguage)
        val actvTheme = findViewById<AutoCompleteTextView>(R.id.actvTheme)
        val switchConfirm = findViewById<MaterialSwitch>(R.id.switchConfirm)

        // Pre-fill stored credentials
        etToken.setText(prefs.safeString(PrefKeys.NUKI_TOKEN, ""))
        etId.setText(prefs.safeString(PrefKeys.NUKI_ID, ""))

        // Only text clears an error: restoring an empty field after a rotation must keep it
        etToken.doAfterTextChanged { if (!it.isNullOrBlank()) tilToken.error = null }
        etId.doAfterTextChanged { if (!it.isNullOrBlank()) tilId.error = null }

        // Language dropdown adapter
        val langLabels = arrayOf(
            getString(R.string.language_english),
            getString(R.string.language_dutch)
        )
        val adapter = ArrayAdapter(this, R.layout.item_dropdown, langLabels)
        actvLanguage.setAdapter(adapter)

        // Select current language in dropdown
        selectedLang = savedInstanceState?.getInt(KEY_LANG) ?: effectiveLangIndex()
        actvLanguage.setText(langLabels[selectedLang], false)
        actvLanguage.setOnItemClickListener { _, _, position, _ -> selectedLang = position }
        // Restoring the text would filter the list down to it, possibly in the old language
        actvLanguage.isSaveEnabled = false

        // Theme dropdown adapter
        val themeLabels = arrayOf(
            getString(R.string.theme_system),
            getString(R.string.theme_light),
            getString(R.string.theme_dark)
        )
        actvTheme.setAdapter(ArrayAdapter(this, R.layout.item_dropdown, themeLabels))

        // Select current theme in dropdown
        val currentTheme = prefs.safeString(PrefKeys.THEME, PrefKeys.THEME_SYSTEM)
        selectedTheme = savedInstanceState?.getInt(KEY_THEME)
            ?: themeValues.indexOf(currentTheme).coerceAtLeast(0)
        actvTheme.setText(themeLabels[selectedTheme], false)
        actvTheme.setOnItemClickListener { _, _, position, _ -> selectedTheme = position }
        actvTheme.isSaveEnabled = false

        // The theme is applied on Save, together with the language, picking one in
        // the dropdown only changes the selection.

        // Dynamic colors switch, default OFF, stored on Save like every other setting
        val switchDynamicColors = findViewById<MaterialSwitch>(R.id.switchDynamicColors)
        switchDynamicColors.isChecked = prefs.safeBoolean(PrefKeys.DYNAMIC_COLORS, PrefKeys.DYNAMIC_COLORS_DEFAULT)

        val switchDemo = findViewById<MaterialSwitch>(R.id.switchDemo)
        switchDemo.isChecked = repository.isDemoMode()

        // Confirmation switch, read from prefs, default ON
        switchConfirm.isChecked = prefs.safeBoolean(PrefKeys.CONFIRM_ACTION, true)

        // Delay slider, read from prefs, default 0 (off)
        val sliderDelay = findViewById<Slider>(R.id.sliderDelay)
        val tvDelayValue = findViewById<TextView>(R.id.tvDelayValue)
        val savedDelay = prefs.safeInt(PrefKeys.OPEN_DELAY_SECONDS, 0)
        sliderDelay.value = savedDelay.toFloat()
        tvDelayValue.text = delayLabel(savedDelay)
        // Also what TalkBack reads: "30 seconds" instead of a bare number
        sliderDelay.setLabelFormatter { delayLabel(it.toInt()) }

        sliderDelay.addOnChangeListener { _, value, _ ->
            tvDelayValue.text = delayLabel(value.toInt())
        }

        // Rate on Play Store
        findViewById<MaterialButton>(R.id.btnRate).setOnClickListener {
            val uri = "market://details?id=${PLAY_PACKAGE}".toUri()
            val fallback =
                "https://play.google.com/store/apps/details?id=${PLAY_PACKAGE}".toUri()
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, fallback))
                } catch (e: Exception) {
                    Toast.makeText(this, R.string.toast_no_browser, Toast.LENGTH_LONG).show()
                }
            }
        }

        // Send feedback
        findViewById<MaterialButton>(R.id.btnFeedback).setOnClickListener {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = "mailto:".toUri()
                putExtra(Intent.EXTRA_EMAIL, arrayOf(FEEDBACK_EMAIL))
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.version_label, BuildConfig.VERSION_NAME))
            }
            try {
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(
                    this, getString(R.string.toast_no_mail_app, FEEDBACK_EMAIL), Toast.LENGTH_LONG
                ).show()
            }
        }

        // Share app
        findViewById<MaterialButton>(R.id.btnShare).setOnClickListener {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.share_subject))
                putExtra(
                    Intent.EXTRA_TEXT,
                    getString(R.string.share_text, PLAY_PACKAGE)
                )
            }
            startActivity(Intent.createChooser(shareIntent, getString(R.string.share_chooser_title)))
        }

        // Version label
        findViewById<TextView>(R.id.tvVersion).text =
            getString(R.string.version_label, BuildConfig.VERSION_NAME)

        // Support the developer, billing setup
        val cardSupporter = findViewById<MaterialCardView>(R.id.cardSupporter)
        val tvSupporterLabel = findViewById<TextView>(R.id.tvSupporterLabel)
        val tvDonationCount = findViewById<TextView>(R.id.tvDonationCount)
        val supportContainer = findViewById<LinearLayout>(R.id.supportButtonsContainer)
        val tvSupportUnavailable = findViewById<TextView>(R.id.tvSupportUnavailable)

        // Show supporter card if user has donated before
        updateSupporterCard(cardSupporter, tvSupporterLabel, tvDonationCount)

        billingHelper = BillingHelper(this, prefs) { success ->
            runOnUiThread {
                // The consume callback can arrive after a rotation or language change
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (success) {
                    updateSupporterCard(cardSupporter, tvSupporterLabel, tvDonationCount)
                    showThankYouDialog()
                } else {
                    Toast.makeText(this, R.string.support_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
        billingHelper?.connect()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                billingHelper?.products?.collect { productList ->
                    supportContainer.removeAllViews()
                    if (productList.isEmpty()) {
                        tvSupportUnavailable.visibility = View.VISIBLE
                    } else {
                        tvSupportUnavailable.visibility = View.GONE
                        for (product in productList) {
                            val price = product.oneTimePurchaseOfferDetails?.formattedPrice ?: ""
                            val label = productIdToLabel(product.productId)
                            val button = MaterialButton(
                                this@SettingsActivity,
                                null,
                                com.google.android.material.R.attr.materialButtonOutlinedStyle
                            ).apply {
                                text = getString(R.string.support_button_label, label, price)
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply {
                                    bottomMargin = (8 * resources.displayMetrics.density).toInt()
                                }
                                setOnClickListener {
                                    billingHelper?.launchPurchase(product)
                                }
                            }
                            supportContainer.addView(button)
                        }
                    }
                }
            }
        }

        // Save credentials + language + confirmation preference
        btnSave.setOnClickListener {
            val token = etToken.text.toString().replace("\\s".toRegex(), "")
            val id = etId.text.toString().replace("\\s".toRegex(), "")

            // Preferences do not depend on the credentials, so persist them either
            // way, otherwise an empty token field would silently discard them.
            persistPendingSettings()

            storeSelectedTheme()
            // Android drops one of two rebuilds asked for at once, and the screen then stays half in
            // the old language. A new language rebuilds the screen, and onCreate applies the theme.
            if (!applySelectedLanguage()) applyStoredTheme()

            if (switchDemo.isChecked != repository.isDemoMode()) {
                repository.setDemoMode(switchDemo.isChecked)
            }
            // The demo needs no credentials; whatever is stored stays for later
            if (switchDemo.isChecked && (token.isEmpty() || id.isEmpty())) {
                finish()
                return@setOnClickListener
            }

            if (token.isEmpty() || id.isEmpty()) {
                tilToken.error = if (token.isEmpty()) getString(R.string.error_token_empty) else null
                tilId.error = if (id.isEmpty()) getString(R.string.error_id_empty) else null
                // Save sits at the bottom of the form; focus scrolls the field into view
                (if (token.isEmpty()) etToken else etId).requestFocus()
                Toast.makeText(this, R.string.toast_fill_all_fields, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            repository.saveCredentials(token, id)
            Toast.makeText(this, R.string.toast_saved, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    /**
     * Write the switches and the delay slider to prefs. Nothing on this screen is
     * stored before Save is pressed, so this is the single place that persists them.
     */
    private fun persistPendingSettings() {
        val switchConfirm = findViewById<MaterialSwitch>(R.id.switchConfirm)
        val switchDynamicColors = findViewById<MaterialSwitch>(R.id.switchDynamicColors)
        val sliderDelay = findViewById<Slider>(R.id.sliderDelay)
        prefs.edit {
            putBoolean(PrefKeys.CONFIRM_ACTION, switchConfirm.isChecked)
            putBoolean(PrefKeys.DYNAMIC_COLORS, switchDynamicColors.isChecked)
            putInt(PrefKeys.OPEN_DELAY_SECONDS, sliderDelay.value.toInt())
        }
    }

    /**
     * Store the theme picked in the dropdown.
     */
    private fun storeSelectedTheme() = prefs.edit { putString(PrefKeys.THEME, themeValues[selectedTheme]) }

    /** Rebuilds the screen, but only when the theme differs from the active one. */
    private fun applyStoredTheme() = AppCompatDelegate.setDefaultNightMode(
        NukiApp.themeToNightMode(prefs.safeString(PrefKeys.THEME, PrefKeys.THEME_SYSTEM))
    )

    /**
     * Apply the language picked in the dropdown, but only when it differs from
     * the active one, setting it always would recreate the Activity on every save
     * and pin a language on a phone where the app simply follows the system.
     * Returns whether it changed.
     */
    private fun applySelectedLanguage(): Boolean {
        if (selectedLang == effectiveLangIndex()) return false
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(langTags[selectedLang]))
        return true
    }

    /** Index of the language on screen now: the app's own choice, else what the system gives us. */
    private fun effectiveLangIndex(): Int {
        val language = AppCompatDelegate.getApplicationLocales()[0]?.language
            ?: resources.configuration.locales[0].language
        return langTags.indexOf(language).coerceAtLeast(0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_LANG, selectedLang)
        outState.putInt(KEY_THEME, selectedTheme)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        // Restored errors keep their old text, which is wrong right after a language change
        val tilToken = findViewById<TextInputLayout>(R.id.tilToken)
        val tilId = findViewById<TextInputLayout>(R.id.tilId)
        if (tilToken.error != null) tilToken.error = getString(R.string.error_token_empty)
        if (tilId.error != null) tilId.error = getString(R.string.error_id_empty)
    }

    override fun onDestroy() {
        billingHelper?.disconnect()
        super.onDestroy()
    }

    /**
     * Show a thank-you dialog after a successful donation.
     */
    private fun showThankYouDialog() {
        val count = BillingHelper.getDonationCount(prefs)
        val message = resources.getQuantityString(R.plurals.supporter_dialog_message, count, count)

        MaterialAlertDialogBuilder(this)
            .setIcon(R.drawable.ic_star_shine)
            .setTitle(R.string.supporter_dialog_title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /**
     * Show or hide the supporter card and update the donation count text.
     */
    private fun updateSupporterCard(
        card: MaterialCardView,
        labelView: TextView,
        countView: TextView
    ) {
        if (BillingHelper.isSupporter(prefs)) {
            card.visibility = View.VISIBLE
            labelView.setText(R.string.supporter_status_label)
            val count = BillingHelper.getDonationCount(prefs)
            countView.text = resources.getQuantityString(
                R.plurals.supporter_donation_count, count, count
            )
        } else {
            card.visibility = View.GONE
        }
    }

    /**
     * Map a product ID to a readable label for the support buttons.
     */
    private fun productIdToLabel(productId: String): String {
        return when (productId) {
            BillingHelper.PRODUCT_SMALL -> getString(R.string.support_label_coffee)
            BillingHelper.PRODUCT_MEDIUM -> getString(R.string.support_label_pizza)
            BillingHelper.PRODUCT_LARGE -> getString(R.string.support_label_dinner)
            else -> getString(R.string.support_label_support)
        }
    }

    /**
     * The open delay in words, for the value label and the slider itself.
     */
    private fun delayLabel(seconds: Int): String {
        return if (seconds == 0) {
            getString(R.string.settings_delay_off)
        } else {
            resources.getQuantityString(R.plurals.settings_delay_value, seconds, seconds)
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    companion object {
        private const val KEY_LANG = "selected_lang"
        private const val KEY_THEME = "selected_theme"

        /** Store listing, also from debug builds (which carry a ".debug" suffix). */
        private const val PLAY_PACKAGE = "com.ddw.nukeyauto"

        private const val FEEDBACK_EMAIL = "hoolite+nukey@gmail.com"
    }
}
