package com.hatsyrei.maidnative.ui.theme

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.data.prefs.SettingsRepository
import com.hatsyrei.maidnative.data.store.NameplateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Art shown behind the resting composer pill. Not a static local: changing it is
 * rare, so only the composer needs to recompose for it.
 */
val LocalNameplate = compositionLocalOf<Painter?> { null }

/** Art that ships with the app; [key] is what the settings store. */
class NameplatePreset(val key: String, @DrawableRes val art: Int, @StringRes val label: Int)

/**
 * In the order the settings show them. Each is black on the left, where the composer's hint sits,
 * and stored small (about 80 to 105px tall): soft art scales up well, and it keeps the APK down.
 */
val NAMEPLATE_PRESETS = listOf(
    NameplatePreset(SettingsRepository.NAMEPLATE_BLOSSOM, R.drawable.nameplate_blossom, R.string.theme_nameplate_blossom),
    NameplatePreset(SettingsRepository.NAMEPLATE_TWILIGHT, R.drawable.nameplate_twilight, R.string.theme_nameplate_twilight),
    NameplatePreset(SettingsRepository.NAMEPLATE_MOONFLOWER, R.drawable.nameplate_moonflower, R.string.theme_nameplate_moonflower),
    NameplatePreset(SettingsRepository.NAMEPLATE_NEON_CLOUDS, R.drawable.nameplate_neon_clouds, R.string.theme_nameplate_neon_clouds),
    NameplatePreset(SettingsRepository.NAMEPLATE_SUNFLOWER, R.drawable.nameplate_sunflower, R.string.theme_nameplate_sunflower),
)

/** Resolves the stored nameplate choice to a painter; custom images decode off the main thread. */
@Composable
fun rememberNameplate(theme: ThemeSettings): Painter? = when (theme.nameplate) {
    SettingsRepository.NAMEPLATE_CUSTOM -> {
        val context = LocalContext.current
        val painter by produceState<Painter?>(null, theme.nameplateStamp) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    NameplateStore(context).decode()?.asImageBitmap()?.let(::BitmapPainter)
                }.getOrNull()
            }
        }
        painter
    }

    else -> NAMEPLATE_PRESETS.firstOrNull { it.key == theme.nameplate }?.let { painterResource(it.art) }
}
