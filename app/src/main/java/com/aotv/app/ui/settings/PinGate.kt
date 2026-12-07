package com.aotv.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import com.aotv.app.data.local.PlatformPrefs
import com.aotv.app.ui.theme.Accent
import com.aotv.app.ui.theme.BackgroundCard
import com.aotv.app.ui.theme.Border
import com.aotv.app.ui.theme.DangerText
import com.aotv.app.ui.theme.TextPrimary
import com.aotv.app.ui.theme.TextSecondary
import javax.inject.Inject

/**
 * OwnTV item 21 (lote v1.54.0) — gates dos PINs novos. O [PlatformPrefs] é
 * singleton (@Inject): os flags de sessão dele valem pro app inteiro e o
 * selectProfile os zera ("liberada até você sair do aplicativo ou trocar de
 * perfil"). Pega por ViewModel p/ GARANTIR a instância do Hilt — criar
 * `PlatformPrefs(context)` na mão (como o Gerenciar canais faz p/ prefs sem
 * fluxo) traria um flag de sessão próprio, desconectado.
 */
@HiltViewModel
class PinGateViewModel @Inject constructor(val prefs: PlatformPrefs) : ViewModel()

/**
 * Gate do PIN das CONFIGURAÇÕES: com PIN definido e a sessão não liberada,
 * mostra a entrada do PIN no lugar do conteúdo. Certo, libera a sessão.
 * Usado no hub das Configurações e nas páginas Cópia de segurança/restauração
 * e Chaves pelo celular (a "sincronização local" da evidência OwnTV).
 */
@Composable
fun SettingsPinGate(onBack: () -> Unit, content: @Composable () -> Unit) {
    val vm: PinGateViewModel = hiltViewModel()
    val unlocked by vm.prefs.settingsPinUnlockedFlow.collectAsStateWithLifecycle()
    if (!vm.prefs.hasSettingsPin || unlocked) {
        content()
        return
    }
    PinEntryPage(
        title = "PIN das Configurações",
        sub = "Digite o PIN das Configurações pra abrir esta tela. Um PIN correto libera até você sair do aplicativo ou trocar de perfil.",
        check = { vm.prefs.checkSettingsPin(it) },
        onOk = { vm.prefs.unlockSettingsForSession() },
        onBack = onBack,
    )
}

/**
 * Gate do PIN das CATEGORIAS nas alterações de personalização: com o toggle
 * "Pedir o PIN nas alterações do toque longo" ligado, pede o PIN das
 * Configurações (o toggle cobre exatamente estas ações na evidência OwnTV —
 * Ocultar, Mover, Renomear, Bloquear categoria); senão, com PIN de categoria
 * definido, pede o das categorias; sem nenhum, abre livre.
 */
@Composable
fun CategoryEditPinGate(onBack: () -> Unit, content: @Composable () -> Unit) {
    val vm: PinGateViewModel = hiltViewModel()
    val prefs = vm.prefs
    val settingsUnlocked by prefs.settingsPinUnlockedFlow.collectAsStateWithLifecycle()
    val categoryUnlocked by prefs.categoryPinUnlockedFlow.collectAsStateWithLifecycle()
    when {
        prefs.menusPedemPin() -> PinEntryPage(
            title = "PIN das Configurações",
            sub = "\"Pedir o PIN nas alterações do toque longo\" está ligado — as alterações de categorias (ocultar, mover, renomear, bloquear) pedem o PIN das Configurações primeiro.",
            check = { prefs.checkSettingsPin(it) },
            onOk = { prefs.unlockSettingsForSession() },
            onBack = onBack,
        )
        prefs.hasCategoryPin && !categoryUnlocked -> PinEntryPage(
            title = "PIN das categorias",
            sub = "As alterações de categorias são guardadas pelo PIN delas. Um PIN correto libera até você sair do aplicativo ou trocar de perfil.",
            check = { prefs.checkCategoryPin(it) },
            onOk = { prefs.unlockCategoryForSession() },
            onBack = onBack,
        )
        else -> content()
    }
}

/**
 * Gate das DEMAIS telas de personalização (Gerenciar canais, Personalizar
 * Início): só o PIN das Configurações QUANDO o toggle "Pedir o PIN nas
 * alterações do toque longo" está ligado (`menusPedemPin`) — estas telas não
 * são de categorias, então NÃO pedem o PIN delas (o gate das categorias fica
 * só na Personalizar e no destranco de grupo).
 */
@Composable
fun SettingsMenusPinGate(onBack: () -> Unit, content: @Composable () -> Unit) {
    val vm: PinGateViewModel = hiltViewModel()
    val unlocked by vm.prefs.settingsPinUnlockedFlow.collectAsStateWithLifecycle()
    if (!vm.prefs.menusPedemPin()) {
        content()
        return
    }
    PinEntryPage(
        title = "PIN das Configurações",
        sub = "\"Pedir o PIN nas alterações do toque longo\" está ligado — as alterações de personalização pedem o PIN das Configurações primeiro. Um PIN correto libera até você sair do aplicativo ou trocar de perfil.",
        check = { vm.prefs.checkSettingsPin(it) },
        onOk = { vm.prefs.unlockSettingsForSession() },
        onBack = onBack,
    )
}

/** Tela de entrada do PIN (não é diálogo — é a tela inteira no lugar do conteúdo). */
@Composable
private fun PinEntryPage(title: String, sub: String, check: (String) -> Boolean, onOk: () -> Unit, onBack: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.align(Alignment.Start)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = TextPrimary)
        }
        Icon(Icons.Filled.Lock, null, tint = Accent)
        Spacer(Modifier.height(8.dp))
        Text(title, color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(sub, color = TextSecondary, fontSize = 13.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(16.dp))
        com.aotv.app.ui.common.TvTextFieldGate { gate ->
            OutlinedTextField(
                value = pin,
                onValueChange = { pin = it.filter(Char::isDigit).take(4); wrong = false },
                label = { Text("PIN (4 dígitos)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                isError = wrong,
                modifier = gate.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent, unfocusedBorderColor = Border,
                    focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, cursorColor = Accent,
                ),
            )
        }
        if (wrong) Text("PIN incorreto.", color = DangerText, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        Button(onClick = { if (check(pin)) onOk() else wrong = true }, enabled = pin.length == 4) {
            Text("Confirmar", color = TextPrimary)
        }
    }
}
