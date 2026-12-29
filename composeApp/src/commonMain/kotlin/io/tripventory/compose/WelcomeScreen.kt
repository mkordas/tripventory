package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.google_g
import io.tripventory.compose.resources.welcome_earth
import io.tripventory.compose.resources.welcome_plane
import org.jetbrains.compose.resources.painterResource
import kotlin.random.Random

@Composable
internal fun WelcomeScreen(
    selectedCode: String,
    language: UiLanguage,
    onLanguage: (String) -> Unit,
    restoring: Boolean,
    busy: Boolean,
    blocked: Boolean,
    error: String?,
    onSignIn: () -> Unit,
    onDemo: (() -> Unit)? = null,
    notice: @Composable () -> Unit,
) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding()) {
        val wide = maxWidth >= 860.dp
        // Preserve the full text scale. Give the actions priority over the decorative
        // globe when the large-text phone layout has no room for both.
        val largeText = LocalDensity.current.fontScale >= 1.5f
        val actionSpace = if (onDemo != null) 452.dp else 380.dp
        val gutter = (maxWidth * .065f).coerceIn(20.dp, 96.dp)
        val globeSize = if (wide) minOf(maxWidth * .49f, maxHeight * .82f, 780.dp)
            else minOf(maxWidth, maxHeight * .48f, 480.dp, (maxHeight - actionSpace).coerceAtLeast(120.dp))
        Canvas(Modifier.matchParentSize()) {
            val sky = Brush.radialGradient(
                listOf(colors.primaryContainer.copy(alpha = .64f), Color.Transparent),
                Offset(size.width * (if (wide) .73f else .5f), size.height * (if (wide) .5f else .32f)),
                globeSize.toPx() * .88f,
            )
            drawRect(sky)
            val random = Random(23)
            repeat((size.width.toDp().value * size.height.toDp().value / 2200).toInt()) {
                drawCircle(
                    colors.secondary,
                    radius = (.35f + random.nextFloat() * .7f).dp.toPx(),
                    center = Offset(random.nextFloat() * size.width, random.nextFloat() * size.height),
                    alpha = random.nextFloat() * .48f,
                )
            }
        }
        Column(
            Modifier.align(Alignment.TopCenter).widthIn(max = 1600.dp).fillMaxSize()
                .verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                .padding(vertical = if (wide) 28.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = gutter),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Icon(painterResource(Res.drawable.welcome_plane), null, Modifier.size(30.dp), tint = colors.tertiary)
                Spacer(Modifier.width(10.dp))
                Text("Tripventory", Modifier.weight(1f), style = if (largeText && !wide) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge, color = colors.onBackground)
                LanguagePicker(selectedCode, language, strings, onLanguage)
            }
            Spacer(Modifier.weight(1f))
            val introduction: @Composable () -> Unit = {
                Column(
                    Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = if (wide) 0.dp else gutter),
                    horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val align = if (wide) TextAlign.Start else TextAlign.Center
                    Text(strings.text(UiText.APP_TAGLINE), color = colors.onBackground, textAlign = align,
                        style = when {
                            largeText -> MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                            wide -> MaterialTheme.typography.displayLarge
                            else -> MaterialTheme.typography.displaySmall
                        })
                    Text(strings.text(UiText.AUTH_DESCRIPTION), Modifier.widthIn(max = 380.dp),
                        style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, textAlign = align)
                    Spacer(Modifier.height(2.dp))
                    if (restoring) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(Modifier.size(24.dp))
                            Text(strings.text(UiText.AUTH_RESTORING), color = colors.onBackground)
                        }
                    } else {
                        Button(
                            onClick = onSignIn,
                            enabled = !busy && !blocked,
                            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().heightIn(min = 56.dp)
                                .testTag("google-sign-in-button"),
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = colors.onPrimary),
                        ) {
                            if (busy) {
                                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            } else {
                                Image(painterResource(Res.drawable.google_g), null, Modifier.size(22.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(strings.text(UiText.AUTH_CONTINUE_GOOGLE), style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center)
                            }
                        }
                        if (onDemo != null) {
                            OutlinedButton(
                                onClick = onDemo,
                                enabled = !busy && !blocked,
                                modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().heightIn(min = 56.dp)
                                    .testTag("demo-code-entry"),
                            ) {
                                Text(strings.text(UiText.DEMO_ENTER), textAlign = TextAlign.Center)
                            }
                        }
                    }
                    notice()
                    error?.let { Text(it, color = colors.error, textAlign = align) }
                }
            }
            if (wide) {
                Row(Modifier.fillMaxWidth().padding(start = gutter, end = gutter / 2),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Box(Modifier.weight(1f)) { introduction() }
                    WelcomeEarth(Modifier.size(globeSize))
                }
            } else {
                if (!largeText) {
                    WelcomeEarth(Modifier.size(globeSize))
                    Spacer(Modifier.height(16.dp))
                }

                introduction()
            }
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(if (wide) 48.dp else 24.dp))
        }
    }
}

// A fixed projection of our Blue Marble and city lights textures keeps sign-in independent
// of the interactive renderer, map data, and the user's private history.
@Composable
private fun WelcomeEarth(modifier: Modifier) {
    val gold = MaterialTheme.colorScheme.tertiary
    BoxWithConstraints(modifier) {
        Image(painterResource(Res.drawable.welcome_earth), null, Modifier.fillMaxSize())
        Canvas(Modifier.matchParentSize()) {
            val s = size.width
            val route = Path().apply {
                moveTo(.06f * s, .57f * s)
                cubicTo(.19f * s, .22f * s, .37f * s, .24f * s, .475f * s, .41f * s)
            }
            drawPath(route, Brush.horizontalGradient(listOf(Color.Transparent, gold, gold), endX = s * .47f),
                style = Stroke(s * .0026f))
            val destination = Offset(.475f * s, .41f * s)
            drawCircle(gold.copy(alpha = .22f), s * .025f, destination)
            drawCircle(gold, s * .014f, destination, style = Stroke(s * .002f))
            drawCircle(Color.White, s * .007f, destination)
        }
        Icon(painterResource(Res.drawable.welcome_plane), null,
            Modifier.offset(maxWidth * .18f, maxHeight * .295f).size(maxWidth * .065f).rotate(4f), tint = Color.White)
    }
}
