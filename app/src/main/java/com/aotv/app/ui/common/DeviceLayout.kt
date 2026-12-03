package com.aotv.app.ui.common

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.aotv.app.data.local.PlatformMode

enum class DeviceLayout(val label: String) {
    TV("TV"), TABLET("Tablet"), PHONE("Celular"),
}

internal fun resolveDeviceLayout(
    mode: PlatformMode,
    televisionMode: Boolean,
    leanback: Boolean,
    televisionFeature: Boolean,
    widthDp: Int,
    heightDp: Int,
    fontScale: Float = 1f,
    /** Tem entrada de toque (FEATURE_TOUCHSCREEN). TV box de verdade NÃO tem —
     *  é o sinal de reservo p/ o fallback abaixo. */
    touchscreen: Boolean = true,
): DeviceLayout {
    val hardwareTv = televisionMode || leanback || televisionFeature
    val textScale = fontScale.coerceAtLeast(1f)
    val tvFits = widthDp / textScale >= 960 && heightDp / textScale >= 540
    // NOVO 4 (lote v1.53.0): TV box sem NENHUM sinal de TV. Alguns aparelhos
    // (box Amlogic/TV stick com ROM enxuta) não declaram leanback, nem
    // FEATURE_TELEVISION, nem o modo TELEVISION do UiModeManager — e caíam no
    // layout de TABLET: pôsteres pequenos, Configurações minúsculas, a Home do
    // celular (uma fileira, sem o menu com Configurações) e a busca pequenas.
    // Um aparelho SEM touchscreen com tela de TV (≥960×540 dp) é TV de
    // controle remoto — não existe tablet sem toque. Celular e tablet têm
    // FEATURE_TOUCHSCREEN, então nada muda p/ eles; a escolha manual do
    // usuário (PlatformMode.PHONE) continua valendo mais que a detecção.
    val probablyTv = !touchscreen && tvFits
    if ((mode != PlatformMode.PHONE && (hardwareTv || probablyTv)) || (mode == PlatformMode.TV && tvFits)) return DeviceLayout.TV

    return if (widthDp >= 600 && heightDp >= 480) DeviceLayout.TABLET else DeviceLayout.PHONE
}

@Suppress("DEPRECATION")
@Composable
fun currentDeviceLayout(mode: PlatformMode): DeviceLayout {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val tvSignals = remember(context, configuration.uiMode) {
        val manager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        // NOVO 4 (lote v1.53.0): 4º sinal — a tela TEM toque? TV box não tem.
        listOf(
            manager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
                (configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION,
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEVISION),
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN),
        )
    }
    return resolveDeviceLayout(
        mode, tvSignals[0], tvSignals[1], tvSignals[2],
        configuration.screenWidthDp, configuration.screenHeightDp,
        configuration.fontScale,
        tvSignals[3],
    )
}
