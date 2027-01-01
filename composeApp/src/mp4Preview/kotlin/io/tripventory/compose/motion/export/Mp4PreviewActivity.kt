package io.tripventory.compose.motion.export

import android.os.Build
import android.os.Bundle
import io.tripventory.compose.motion.export.PreviewRender.busy
import io.tripventory.compose.motion.export.PreviewRender.status
import io.tripventory.compose.motion.export.PreviewRender.report
import io.tripventory.compose.motion.export.PreviewRender.result
import io.tripventory.compose.motion.export.PreviewRender.frameCount
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.coroutines.*
import java.io.File

/** Standalone debug launcher. No sign-in, user data, network endpoint or external inputs. */
class Mp4PreviewActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var delivering by mutableStateOf(false)
    private var profiles by mutableStateOf(emptyMap<MotionOutputProfile, String>())
    private val accent = Color(0xFF76E1CA)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AndroidMotionHost.install(this)
        if (Build.VERSION.SDK_INT >= 33 && savedInstanceState == null &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean("asked", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply()
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = accent, surface = Color(0xFF0D1624))) {
                Surface(Modifier.fillMaxSize()) { Panel() }
            }
        }
        scope.launch {
            profiles = withContext(Dispatchers.IO) { androidMotionCodecs() }
            if (busy || result != null) return@launch
            result = PreviewRender.destination(this@Mp4PreviewActivity).takeIf { it.isFile }
            status = if (result != null) "Ostatni film jest gotowy." else if (profiles.isEmpty()) "Telefon nie zgłasza obsługi żadnego z wymaganych profili H.264 w 4K przy 60 kl./s."
            else "Wybierz format. Możesz schować aplikację po rozpoczęciu eksportu."
        }
    }

    @Composable private fun Panel() {
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("TRIPVENTORY   /   WRAPPED", color = accent, style = MaterialTheme.typography.labelLarge)
            Text("Test eksportu MP4", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("10 sekund • 60 kl./s • bez dźwięku")
            Text("Film powstaje na telefonie z przykładowych danych. Eksport działa w tle. Włącz powiadomienia, aby śledzić postęp.",
                color = Color(0xFFB8C9D9))
            MotionOutputProfile.allNative.forEach { p ->
                val label = if (p.height == 3840) "Relacja 9:16" else "Post 4:5"
                Button(onClick = { PreviewRender.launch(this@Mp4PreviewActivity, p) }, enabled = !busy && !delivering && p in profiles,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                    Text("$label   ·   ${p.width} × ${p.height}")
                }
            }
            if (busy) {
                LinearProgressIndicator(progress = { frameCount / 600f }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { PreviewRender.cancel(this@Mp4PreviewActivity) }) { Text("Anuluj") }
            }
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF192A3C))) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(status, fontWeight = FontWeight.SemiBold)
                    SelectionContainer {
                        Text("${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE}\n$report".trimEnd(),
                            style = MaterialTheme.typography.bodyMedium, color = Color(0xFFC6D8EA))
                    }
                }
            }
            if (result != null && !busy && !delivering) {
                Button(onClick = { deliver(false) }, modifier = Modifier.fillMaxWidth()) { Text("Zapisz w galerii") }
                OutlinedButton(onClick = { deliver(true) }, modifier = Modifier.fillMaxWidth()) { Text("Udostępnij film") }
            }
        }
    }

    private fun start(block: suspend () -> Unit) {
        if (busy || delivering) return
        delivering = true
        scope.launch {
            try { block() }
            catch (_: CancellationException) { status = "Anulowano przekazywanie filmu." }
            catch (_: Exception) { status = "Nie udało się przekazać filmu." }
            finally { delivering = false }
        }
    }

    private fun deliver(share: Boolean) = start {
        val file = requireNotNull(result)
        status = "Przygotowuję kopię…"
        val ok = AndroidVideoDelivery(applicationContext).deliver("Tripventory-${file.name}", share) { write ->
            file.inputStream().use { input ->
                val buffer = ByteArray(512 * 1024)
                while (true) {
                    val n = withContext(Dispatchers.IO) { input.read(buffer) }
                    if (n < 0) break
                    write(buffer.copyOf(n))
                }
            }
        }
        status = when {
            !ok -> "Nie udało się przekazać filmu. Spróbuj ponownie."
            share -> "Otwarto panel udostępniania."
            else -> "Film zapisano w galerii."
        }
    }

    override fun onStart() { super.onStart(); AndroidMotionHost.setForeground(true) }
    override fun onStop() {
        AndroidMotionHost.setForeground(false)
        super.onStop()
    }
    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
