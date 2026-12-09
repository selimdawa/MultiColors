package io.selimdawa.multicolors

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Looper
import android.os.MessageQueue
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.isNotEmpty
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.lifecycleScope
import io.selimdawa.multicolors.databinding.DialogThemeSelectorBinding
import io.selimdawa.multicolors.databinding.ItemThemeBinding
import io.selimdawa.multicolors.databinding.ItemThemeManageBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import android.R as AndroidR
import androidx.appcompat.R as AppCompatR

/**
 * Extension property to access the DataStore instance for Multi Colors preferences.
 */
val Context.multiColorDataStore by preferencesDataStore(name = DATA.PREFS_NAME)

/**
 * Central singleton manager for handling theme switching, night mode preferences,
 * activity transitions, and DataStore persistence across the app.
 */
object MultiColorManager {
    private val themeKey = stringPreferencesKey(DATA.KEY_THEME)
    private val nightModeKey = intPreferencesKey(DATA.KEY_NIGHT_MODE)
    private val hiddenThemesKey = stringSetPreferencesKey(DATA.KEY_HIDDEN_THEMES)
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _currentThemeId = MutableStateFlow(DATA.DEFAULT_THEME_ID)

    /**
     * Reactive StateFlow representing the currently selected theme ID.
     */
    val currentThemeId: StateFlow<String> = _currentThemeId.asStateFlow()

    private val _nightMode = MutableStateFlow(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    /**
     * Reactive StateFlow representing the current night mode setting.
     */
    val nightMode: StateFlow<Int> = _nightMode.asStateFlow()

    private val _hiddenThemes = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Reactive StateFlow representing the set of theme IDs hidden by the user.
     */
    val hiddenThemes: StateFlow<Set<String>> = _hiddenThemes.asStateFlow()

    /**
     * Flag to enable Safe Mode fallback if a custom theme fails to apply.
     */
    var isThemeSafeModeEnabled = true

    /**
     * Set of theme IDs that should be excluded from the theme selection list.
     * Developers can use this to hide themes they don't want to offer in their app.
     */
    var excludedThemeIds: Set<String> = emptySet()

    /**
     * Initializes the MultiColorManager with the Application instance.
     * Sets up reactive DataStore observers and activity lifecycle callbacks.
     */
    fun init(application: Application) {
        // Read initial values synchronously to avoid race condition on first activity startup
        val savedThemeId: String
        val savedNightMode: Int

        runBlocking {
            val prefs = application.multiColorDataStore.data.first()
            savedThemeId = prefs[themeKey] ?: DATA.DEFAULT_THEME_ID
            savedNightMode = prefs[nightModeKey] ?: AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }

        _currentThemeId.value = savedThemeId
        _nightMode.value = savedNightMode
        AppCompatDelegate.setDefaultNightMode(savedNightMode)

        preloadThemesIdle(application)

        managerScope.launch(Dispatchers.IO) {
            application.multiColorDataStore.data.collectLatest { prefs ->
                val themeId = prefs[themeKey] ?: DATA.DEFAULT_THEME_ID
                if (_currentThemeId.value != themeId) {
                    _currentThemeId.value = themeId
                }

                val mode = prefs[nightModeKey] ?: AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                if (_nightMode.value != mode) {
                    _nightMode.value = mode
                    managerScope.launch(Dispatchers.Main) {
                        AppCompatDelegate.setDefaultNightMode(mode)
                    }
                }

                val hidden = prefs[hiddenThemesKey] ?: emptySet()
                if (_hiddenThemes.value != hidden) {
                    _hiddenThemes.value = hidden
                }
            }
        }

        application.registerActivityLifecycleCallbacks(object :
            Application.ActivityLifecycleCallbacks {

            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                applyNightMode(activity)
                applyTheme(activity)
                ThemeAnimationHelper.prepareTransition(activity)
                NightModeAnimationHelper.prepareTransition(activity)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                ThemeAnimationHelper.checkAndPerformRevealAnimation(activity)
                NightModeAnimationHelper.checkAndPerformRevealAnimation(activity)
                (activity as? ComponentActivity)?.let { componentActivity ->
                    val themeAtCreation = _currentThemeId.value
                    val modeAtCreation = _nightMode.value

                    componentActivity.lifecycleScope.launch {
                        currentThemeId.collectLatest { themeId ->
                            if (themeAtCreation.isNotEmpty() && themeAtCreation != themeId) {
                                if (!activity.isFinishing && !activity.isDestroyed) {
                                    ThemeAnimationHelper.startThemeChangeAnimation(activity)
                                }
                            }
                        }
                    }

                    componentActivity.lifecycleScope.launch {
                        nightMode.collectLatest { mode ->
                            if (modeAtCreation != mode) {
                                if (!activity.isFinishing && !activity.isDestroyed) {
                                    // AppCompatActivity is already handled by AppCompatDelegate.setDefaultNightMode
                                    if (activity !is AppCompatActivity) {
                                        applyNightMode(activity)
                                        activity.recreate()
                                    }
                                }
                            }
                        }
                    }
                }
            }

            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    /**
     * Preloads theme resources during idle main loop execution to speed up dialog and UI rendering.
     */
    fun preloadThemesIdle(context: Context) {
        val allThemes = ThemeRegistry.getAllThemes().filter { it.id !in excludedThemeIds }
        val queue = Looper.myQueue()
        var index = 0

        val idleHandler = MessageQueue.IdleHandler {
            if (index < allThemes.size) {
                val theme = allThemes[index]
                getThemeBackground(context, theme)
                index++
                // Return true to keep the handler active for the next theme
                index < allThemes.size
            } else {
                // All themes preloaded
                false
            }
        }
        queue.addIdleHandler(idleHandler)
    }

    /**
     * Applies the active MultiColor theme style to the provided Activity or Context.
     */
    fun applyTheme(context: Context) {
        var themeId = _currentThemeId.value.ifEmpty { DATA.DEFAULT_THEME_ID }

        if (themeId in excludedThemeIds && themeId != DATA.DEFAULT_THEME_ID) {
            themeId = DATA.DEFAULT_THEME_ID
        }

        if (isThemeSafeModeEnabled) {
            try {
                performApplyTheme(context, themeId)
            } catch (_: Exception) {
                // Safe Mode: Fallback to default theme
                _currentThemeId.value = DATA.DEFAULT_THEME_ID
                context.setTheme(R.style.MC_Base_Theme)

                // Persist the fallback theme to prevent future crashes
                managerScope.launch(Dispatchers.IO) {
                    context.multiColorDataStore.edit { prefs ->
                        prefs[themeKey] = DATA.DEFAULT_THEME_ID
                    }
                }
            }
        } else {
            performApplyTheme(context, themeId)
        }
    }

    private fun performApplyTheme(context: Context, themeId: String) {
        val theme = ThemeRegistry.getTheme(themeId)
        val styleRes = theme.styleRes
        if (styleRes != null) {
            context.setTheme(styleRes)
        } else {
            context.setTheme(R.style.MC_Base_Theme)
        }
    }

    /**
     * Applies the active night mode configuration to the context resources.
     */
    @Suppress("DEPRECATION")
    fun applyNightMode(context: Context) {
        val mode = _nightMode.value
        val resources = context.resources
        val config = resources.configuration
        val newNightMode = when (mode) {
            AppCompatDelegate.MODE_NIGHT_YES -> Configuration.UI_MODE_NIGHT_YES
            AppCompatDelegate.MODE_NIGHT_NO -> Configuration.UI_MODE_NIGHT_NO
            else -> return
        }
        if ((config.uiMode and Configuration.UI_MODE_NIGHT_MASK) != newNightMode) {
            config.uiMode =
                (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or newNightMode
            resources.updateConfiguration(config, resources.displayMetrics)
        }
    }

    /**
     * Updates the night mode and persists the preference to DataStore asynchronously.
     * @param context The context used to access DataStore.
     * @param mode One of [AppCompatDelegate.MODE_NIGHT_NO], [AppCompatDelegate.MODE_NIGHT_YES], or [AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM].
     */
    fun setNightMode(context: Context, mode: Int) {
        if (_nightMode.value == mode) return

        _nightMode.value = mode
        AppCompatDelegate.setDefaultNightMode(mode)
        managerScope.launch(Dispatchers.IO) {
            context.multiColorDataStore.edit { prefs ->
                prefs[nightModeKey] = mode
            }
        }
    }

    /**
     * Displays the interactive theme selection dialog for the given Activity.
     */
    fun showThemeDialog(activity: ComponentActivity) {
        val dialogBinding = DialogThemeSelectorBinding.inflate(activity.layoutInflater)
        val dialog = AlertDialog.Builder(activity).setView(dialogBinding.root).create()

        dialog.window?.setBackgroundDrawableResource(AndroidR.color.transparent)
        dialog.show()

        val width = (activity.resources.displayMetrics.widthPixels * 0.9).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)

        val allThemes = ThemeRegistry.getAllThemes().filter { it.id !in excludedThemeIds }
        val hiddenIds = _hiddenThemes.value
        val themesToShow = allThemes.filter { it.id !in hiddenIds }

        val currentThemeId = _currentThemeId.value
        themesToShow.forEach { theme ->
            val itemBinding = ItemThemeBinding.inflate(activity.layoutInflater)
            itemBinding.themeNameText.text = activity.getString(theme.nameRes)
            itemBinding.themeColorView.background = getThemeBackground(activity, theme)

            if (theme.id.equals(currentThemeId, ignoreCase = true)) {
                itemBinding.rootCard.strokeWidth = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 1f, activity.resources.displayMetrics
                ).toInt()
                val typedValue = TypedValue()
                if (activity.theme.resolveAttribute(
                        AppCompatR.attr.colorError, typedValue, true
                    )
                ) {
                    itemBinding.rootCard.strokeColor = typedValue.data
                }
            } else {
                itemBinding.rootCard.strokeWidth = 0
            }

            itemBinding.root.setOnClickListener { view ->
                val newThemeId = theme.id
                val currentId = _currentThemeId.value

                // 1. Prevent double-clicking if it is the currently selected theme
                if (newThemeId.equals(currentId, ignoreCase = true)) {
                    dialog.dismiss()
                    return@setOnClickListener
                }

                ThemeAnimationHelper.performAnimatedAction(
                    activity, view, ThemeAnimationHelper.AnimationType.INWARD
                ) {
                    _currentThemeId.value = newThemeId
                    managerScope.launch(Dispatchers.IO) {
                        activity.multiColorDataStore.edit { prefs -> prefs[themeKey] = newThemeId }
                    }
                }
                dialog.dismiss()
            }

            val targetFlexbox = when {
                theme.colors.size == 3 || theme.id.startsWith("G3_") -> dialogBinding.gradient3Flexbox
                theme.id.startsWith("G2_") || (theme.colors.size == 2 && theme.colors[0] != theme.colors[1]) -> dialogBinding.gradient2Flexbox
                else -> dialogBinding.solidFlexbox
            }
            targetFlexbox.addView(itemBinding.root)
        }

        // Hide empty categories
        dialogBinding.tvSolid.visibility =
            if (dialogBinding.solidFlexbox.isNotEmpty()) View.VISIBLE else View.GONE
        dialogBinding.tvGradient2.visibility =
            if (dialogBinding.gradient2Flexbox.isNotEmpty()) View.VISIBLE else View.GONE
        dialogBinding.tvGradient3.visibility =
            if (dialogBinding.gradient3Flexbox.isNotEmpty()) View.VISIBLE else View.GONE

        dialogBinding.btnEditThemes.setOnClickListener {
            dialog.dismiss()
            showManageThemesDialog(activity)
        }
    }

    private fun showManageThemesDialog(activity: ComponentActivity) {
        val allThemes = ThemeRegistry.getAllThemes().filter { it.id !in excludedThemeIds }
        val currentThemeId = _currentThemeId.value

        val dialogBinding = DialogThemeSelectorBinding.inflate(activity.layoutInflater)
        dialogBinding.dialogTitle.text = activity.getString(R.string.mc_manage_themes)
        dialogBinding.btnEditThemes.visibility = View.GONE
        dialogBinding.btnBack.visibility = View.VISIBLE

        val dialog = AlertDialog.Builder(activity).setView(dialogBinding.root).create()
        dialog.window?.setBackgroundDrawableResource(AndroidR.color.transparent)
        dialog.show()

        dialogBinding.btnBack.setOnClickListener {
            showThemeDialog(activity)
            dialog.dismiss()
        }

        val width = (activity.resources.displayMetrics.widthPixels * 0.9).toInt()
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)

        // Optimized approach: Create views once, then update states
        val itemViews = mutableMapOf<String, ItemThemeManageBinding>()

        allThemes.forEach { theme ->
            val itemBinding = ItemThemeManageBinding.inflate(activity.layoutInflater)
            itemBinding.themeNameText.text = activity.getString(theme.nameRes)
            itemBinding.themeColorView.background = getThemeBackground(activity, theme)
            itemViews[theme.id] = itemBinding

            if (theme.id.equals(currentThemeId, ignoreCase = true)) {
                itemBinding.rootCard.strokeWidth = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 1f, activity.resources.displayMetrics
                ).toInt()
                val typedValue = TypedValue()
                if (activity.theme.resolveAttribute(AppCompatR.attr.colorError, typedValue, true)) {
                    itemBinding.rootCard.strokeColor = typedValue.data
                }
            }

            val root = itemBinding.root
            val targetFlexbox = when {
                theme.colors.size == 3 || theme.id.startsWith("G3_") -> dialogBinding.gradient3Flexbox
                theme.id.startsWith("G2_") || (theme.colors.size == 2 && theme.colors[0] != theme.colors[1]) -> dialogBinding.gradient2Flexbox
                else -> dialogBinding.solidFlexbox
            }
            targetFlexbox.addView(root)

            itemBinding.themeClickArea.setOnClickListener {
                managerScope.launch(Dispatchers.IO) {
                    activity.multiColorDataStore.edit { p ->
                        val currentHidden = p[hiddenThemesKey]?.toMutableSet() ?: mutableSetOf()
                        if (currentHidden.contains(theme.id)) {
                            currentHidden.remove(theme.id)
                        } else {
                            currentHidden.add(theme.id)
                        }
                        p[hiddenThemesKey] = currentHidden
                    }
                }
            }
        }

        activity.lifecycleScope.launch {
            hiddenThemes.collectLatest { hiddenIds ->
                allThemes.forEach { theme ->
                    val itemBinding = itemViews[theme.id] ?: return@forEach
                    val isVisible = !hiddenIds.contains(theme.id)

                    // Update ONLY the state, extremely fast!
                    itemBinding.statusIcon.setImageResource(
                        if (isVisible) AndroidR.drawable.ic_delete
                        else AndroidR.drawable.ic_input_add
                    )
                    itemBinding.statusIcon.setColorFilter(if (isVisible) Color.RED else Color.GREEN)
                }

                // Update headers visibility once
                dialogBinding.tvSolid.visibility =
                    if (dialogBinding.solidFlexbox.isNotEmpty()) View.VISIBLE else View.GONE
                dialogBinding.tvGradient2.visibility =
                    if (dialogBinding.gradient2Flexbox.isNotEmpty()) View.VISIBLE else View.GONE
                dialogBinding.tvGradient3.visibility =
                    if (dialogBinding.gradient3Flexbox.isNotEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    /**
     * Resolves and returns the Drawable background representation of the given MultiColorTheme.
     */
    fun getThemeBackground(context: Context, theme: MultiColorTheme): Drawable {
        val themeId = theme.id
        val attrId = R.attr.mc_bg
        val isNightMode =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        MultiColorCache.getDrawable(themeId, attrId, isNightMode)?.let { return it.mutate() }

        val styleRes = theme.styleRes
        val drawable = when {
            isNightMode && theme.darkColors.isNotEmpty() -> {
                if (theme.darkColors.size == 1) {
                    GradientDrawable().apply {
                        setColor(theme.darkColors[0])
                        shape = GradientDrawable.RECTANGLE
                    }
                } else {
                    GradientDrawable(theme.orientation, theme.darkColors.toIntArray())
                }
            }

            theme.colors.isNotEmpty() -> {
                if (theme.colors.size == 1) {
                    GradientDrawable().apply {
                        setColor(theme.colors[0])
                        shape = GradientDrawable.RECTANGLE
                    }
                } else {
                    GradientDrawable(theme.orientation, theme.colors.toIntArray())
                }
            }

            styleRes != null -> {
                if (theme.id.startsWith("G3_")) {
                    val typedValue = TypedValue()
                    val c = context.resources.newTheme().apply { applyStyle(styleRes, true) }

                    val colors = IntArray(3)
                    val attrs = intArrayOf(R.attr.mc_track, R.attr.mc_center, R.attr.mc_tick)

                    attrs.forEachIndexed { i, attr ->
                        c.resolveAttribute(attr, typedValue, true)
                        colors[i] = if (typedValue.resourceId != 0) ResourcesCompat.getColor(
                            context.resources, typedValue.resourceId, c
                        ) else typedValue.data
                    }
                    GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors)
                } else {
                    val customTheme = context.resources.newTheme()
                    customTheme.applyStyle(styleRes, true)
                    resolveThemeDrawable(context, customTheme, attrId)
                }
            }

            else -> {
                ResourcesCompat.getColor(
                    context.resources, R.color.mc_fallback_color, context.theme
                ).toDrawable()
            }
        }

        MultiColorCache.putDrawable(themeId, attrId, drawable, isNightMode)
        return drawable
    }

    private fun resolveThemeDrawable(
        context: Context, theme: Resources.Theme, attrToResolve: Int
    ): Drawable {
        val typedValue = TypedValue()
        val attrIds = intArrayOf(
            attrToResolve, AndroidR.attr.background, AndroidR.attr.colorBackground
        )

        var resolved = false
        for (attrId in attrIds) {
            if (attrId != 0 && theme.resolveAttribute(attrId, typedValue, true)) {
                resolved = true
                break
            }
        }

        return if (resolved && typedValue.resourceId != 0) {
            ResourcesCompat.getDrawable(context.resources, typedValue.resourceId, theme)!!
        } else if (resolved) {
            typedValue.data.toDrawable()
        } else {
            ResourcesCompat.getColor(context.resources, R.color.mc_fallback_color, theme)
                .toDrawable()
        }
    }

    /**
     * Gets the currently active [MultiColorTheme] data object.
     */
    fun getCurrentTheme(context: Context): MultiColorTheme {
        val id = currentThemeId.value.ifEmpty { DATA.DEFAULT_THEME_ID }
        return ThemeRegistry.getTheme(id)
    }

    private val themeColorsCache = mutableMapOf<String, IntArray>()

    /**
     * Resolves and returns the array of color integers for the given [MultiColorTheme].
     */
    fun getThemeColors(context: Context, theme: MultiColorTheme): IntArray {
        val themeId = theme.id
        val isNightMode =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val cacheKey = "${themeId}_${if (isNightMode) "N" else "D"}"

        themeColorsCache[cacheKey]?.let { return it }

        val styleRes = theme.styleRes
        val colors = if (isNightMode && theme.darkColors.isNotEmpty()) {
            if (theme.darkColors.size == 1) intArrayOf(theme.darkColors[0], theme.darkColors[0])
            else theme.darkColors.toIntArray()
        } else if (theme.colors.isNotEmpty()) {
            if (theme.colors.size == 1) intArrayOf(theme.colors[0], theme.colors[0])
            else theme.colors.toIntArray()
        } else if (styleRes != null) {
            val typedValue = TypedValue()
            val themeObj = context.resources.newTheme().apply { applyStyle(styleRes, true) }

            fun resolveColor(attr: Int): Int? {
                return if (themeObj.resolveAttribute(attr, typedValue, true)) {
                    if (typedValue.resourceId != 0) {
                        ResourcesCompat.getColor(context.resources, typedValue.resourceId, themeObj)
                    } else {
                        typedValue.data
                    }
                } else null
            }

            val track = resolveColor(R.attr.mc_track)
            val center = resolveColor(R.attr.mc_center)
            val tick = resolveColor(R.attr.mc_tick)

            if (track != null && tick != null) {
                if (track == tick) {
                    intArrayOf(track, track)
                } else {
                    // Only include center if it's explicitly defined and different
                    if (center != null && center != 0 && center != track && center != tick) {
                        intArrayOf(track, center, tick)
                    } else {
                        intArrayOf(track, tick)
                    }
                }
            } else {
                // Fallback to primary/accent
                val primary = resolveColor(AppCompatR.attr.colorPrimary)
                val accent = resolveColor(AppCompatR.attr.colorAccent)
                if (primary != null && accent != null) {
                    intArrayOf(primary, accent)
                } else {
                    null
                }
            }
        } else null

        val finalColors = colors ?: DATA.Rainbow.colorsInt

        themeColorsCache[cacheKey] = finalColors
        return finalColors
    }
}