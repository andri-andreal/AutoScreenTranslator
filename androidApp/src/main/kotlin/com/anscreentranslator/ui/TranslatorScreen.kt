package com.anscreentranslator.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.anscreentranslator.TranslatorRuntime
import com.anscreentranslator.core.lang.AUTO_LANGUAGE
import com.anscreentranslator.core.lang.LanguageOption
import com.anscreentranslator.core.lang.SUPPORTED_LANGUAGES
import com.anscreentranslator.core.lang.languageName
import com.anscreentranslator.core.settings.AppSettings
import com.anscreentranslator.core.settings.sanitized
import com.anscreentranslator.core.status.TranslatorPhase
import com.anscreentranslator.core.status.TranslatorStatus
import com.anscreentranslator.data.SettingsStore
import kotlin.math.roundToInt

@Composable
fun TranslatorScreen(
    settingsStore: SettingsStore,
    settingsReloadTick: Int,
    overlayGranted: Boolean,
    notificationsGranted: Boolean,
    onRequestOverlay: () -> Unit,
    onRequestNotifications: () -> Unit,
    onToggleRunning: (AppSettings) -> Unit,
    onSettingsChanged: (AppSettings) -> Unit,
) {
    var settings by remember(settingsReloadTick) { mutableStateOf(settingsStore.load()) }
    val settingsRevision by TranslatorRuntime.settingsRevision.collectAsState()
    LaunchedEffect(settingsRevision) {
        val loaded = settingsStore.load()
        if (loaded != settings) settings = loaded
    }
    val status by TranslatorRuntime.status.collectAsState()
    val sortedLanguages = remember { SUPPORTED_LANGUAGES.sortedBy { it.name.lowercase() } }

    fun updateSettings(newSettings: AppSettings) {
        val clean = newSettings.sanitized()
        if (clean == settings) return
        settings = clean
        settingsStore.save(clean)
        onSettingsChanged(clean)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column {
                Text(
                    text = "AutoScreenTranslator",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Terjemahkan teks di layar secara otomatis",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            StatusCard(status)

            if (!overlayGranted || !notificationsGranted) {
                PermissionCard(
                    overlayGranted = overlayGranted,
                    notificationsGranted = notificationsGranted,
                    onRequestOverlay = onRequestOverlay,
                    onRequestNotifications = onRequestNotifications,
                )
            }

            SectionTitle("Bahasa")
            LanguageDropdown(
                label = "Bahasa sumber",
                selectedCode = settings.sourceLanguage,
                options = listOf(LanguageOption(AUTO_LANGUAGE, "Deteksi otomatis")) + sortedLanguages,
                onSelect = { code -> updateSettings(settings.copy(sourceLanguage = code)) },
            )
            LanguageDropdown(
                label = "Terjemahkan ke",
                selectedCode = settings.targetLanguage,
                options = sortedLanguages,
                onSelect = { code -> updateSettings(settings.copy(targetLanguage = code)) },
            )

            SectionTitle("Kecepatan & tampilan")
            SliderSetting(
                label = "Jeda pemindaian layar",
                valueLabel = settings.scanIntervalMs.toString() + " ms",
                value = settings.scanIntervalMs.toFloat(),
                range = 300f..2000f,
                onChange = { value ->
                    updateSettings(settings.copy(scanIntervalMs = (value / 50f).roundToInt() * 50))
                },
            )
            SliderSetting(
                label = "Ukuran teks overlay",
                valueLabel = (settings.textScale * 100).roundToInt().toString() + "%",
                value = settings.textScale,
                range = 0.6f..1.6f,
                onChange = { value ->
                    updateSettings(settings.copy(textScale = (value * 100).roundToInt() / 100f))
                },
            )

            Button(
                onClick = { onToggleRunning(settings) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(14.dp),
                colors = if (status.running) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
            ) {
                Text(
                    text = if (status.running) "Hentikan Terjemahan" else "Mulai Terjemahkan Layar",
                    fontWeight = FontWeight.Bold,
                )
            }

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                ),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Cara kerja singkat",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "1. Izinkan menampilkan di atas aplikasi lain.\n" +
                            "2. Tekan mulai, lalu setujui dialog rekam layar Android.\n" +
                            "3. Buka aplikasi atau halaman apa pun - teks asing yang terdeteksi akan ditutupi terjemahannya.\n" +
                            "4. Model bahasa diunduh sekali saat pertama dipakai (butuh internet).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Catatan: layar yang dilindungi FLAG_SECURE (m-banking, DRM) akan tampak hitam dan tidak bisa diterjemahkan. Layar yang diputar setelah mulai belum didukung pada versi ini.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun StatusCard(status: TranslatorStatus) {
    val dotColor = when {
        status.phase == TranslatorPhase.ERROR -> MaterialTheme.colorScheme.error
        status.running -> Color(0xFF4ADE80)
        else -> MaterialTheme.colorScheme.outline
    }
    val title = when {
        status.running -> "Aktif"
        status.phase == TranslatorPhase.ERROR -> "Gagal"
        else -> "Nonaktif"
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(dotColor, CircleShape)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = status.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (status.running && status.phase == TranslatorPhase.STARTING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (status.detectedLanguage != null || status.translatedBlocks > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Bahasa terdeteksi: " + (status.detectedLanguage?.let(::languageName) ?: "-"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = status.translatedBlocks.toString() + " blok",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionCard(
    overlayGranted: Boolean,
    notificationsGranted: Boolean,
    onRequestOverlay: () -> Unit,
    onRequestNotifications: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Izin yang diperlukan", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            PermissionRow(
                title = "Tampilkan di atas aplikasi lain",
                granted = overlayGranted,
                actionLabel = "Beri izin",
                onAction = onRequestOverlay,
            )
            PermissionRow(
                title = "Notifikasi (status layanan)",
                granted = notificationsGranted,
                actionLabel = "Izinkan",
                onAction = onRequestNotifications,
            )
        }
    }
}

@Composable
private fun PermissionRow(title: String, granted: Boolean, actionLabel: String, onAction: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (granted) "\u2713" else "\u2715",
            color = if (granted) Color(0xFF4ADE80) else MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.Bold,
        )
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        if (!granted) {
            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun LanguageDropdown(
    label: String,
    selectedCode: String,
    options: List<LanguageOption>,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    text = languageName(selectedCode),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Start,
                )
                Text("\u25BE")
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.heightIn(max = 360.dp),
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (option.code == selectedCode) "\u2713 " + option.name else option.name,
                            )
                        },
                        onClick = {
                            expanded = false
                            onSelect(option.code)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SliderSetting(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
        )
    }
}
