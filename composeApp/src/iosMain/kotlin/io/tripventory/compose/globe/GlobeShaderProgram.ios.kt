package io.tripventory.compose.globe

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposeShader
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

internal actual fun createGlobeShaderProgram(source: String): GlobeShaderProgram? =
    runCatching { SkiaGlobeShaderProgram(RuntimeEffect.makeForShader(source)) }.getOrNull()

private class SkiaGlobeShaderProgram(effect: RuntimeEffect) : GlobeShaderProgram {
    private val builder = RuntimeShaderBuilder(effect)

    override fun uniform(name: String, vararg values: Float) = when (values.size) {
        1 -> builder.uniform(name, values[0])
        2 -> builder.uniform(name, values[0], values[1])
        3 -> builder.uniform(name, values[0], values[1], values[2])
        else -> builder.uniform(name, values[0], values[1], values[2], values[3])
    }

    // Longitude wraps, latitude does not.
    override fun texture(name: String, image: ImageBitmap) = builder.child(
        name,
        image.asSkiaBitmap().makeShader(FilterTileMode.REPEAT, FilterTileMode.CLAMP, FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE), null),
    )

    override fun brush(): Brush = ShaderBrush(builder.makeShader().asComposeShader())
}
