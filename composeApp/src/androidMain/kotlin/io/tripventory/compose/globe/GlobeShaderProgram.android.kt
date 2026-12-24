package io.tripventory.compose.globe

import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap

/** AGSL needs Android 13; older versions return null and use the gradient fallback. */
internal actual fun createGlobeShaderProgram(source: String): GlobeShaderProgram? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        runCatching { AndroidGlobeShaderProgram(RuntimeShader(source)) }.getOrNull()
    } else {
        null
    }

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AndroidGlobeShaderProgram(private val shader: RuntimeShader) : GlobeShaderProgram {
    override fun uniform(name: String, vararg values: Float) = shader.setFloatUniform(name, values)

    // Longitude wraps, latitude does not.
    override fun texture(name: String, image: ImageBitmap) =
        shader.setInputShader(name, BitmapShader(image.asAndroidBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.CLAMP))

    override fun brush(): Brush = ShaderBrush(shader)
}
