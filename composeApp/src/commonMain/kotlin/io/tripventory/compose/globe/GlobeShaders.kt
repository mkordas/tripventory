package io.tripventory.compose.globe

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap

/**
 * A compiled fragment program drawn as a Compose [Brush], so per-pixel light shares one canvas, one frame and one
 * camera with vector geography, routes and labels. The language subset is valid in both SkSL and AGSL.
 */
internal interface GlobeShaderProgram {
    fun uniform(name: String, vararg values: Float)
    fun texture(name: String, image: ImageBitmap)
    fun brush(): Brush
}

/** Null when the device cannot run fragment programs (Android 12 and older); callers use the gradient fallback. */
internal expect fun createGlobeShaderProgram(source: String): GlobeShaderProgram?

internal object GlobeShaders {
    /** Whether this device runs fragment programs; without them only the Atlas can be drawn. */
    val isSupported: Boolean by lazy {
        createGlobeShaderProgram(SURFACE) != null && createGlobeShaderProgram(LIGHT) != null &&
            createGlobeShaderProgram(IMAGERY) != null
    }

    /** Camera ray against the unit sphere with an analytic, resolution-independent limb. */
    private const val RAY = """
uniform float3 uEye;
uniform float3 uLook;
uniform float3 uRight;
uniform float3 uUp;
uniform float3 uSun;
uniform float2 uCenter;
uniform float uFocal;
uniform float uTangent2;
uniform float uSunlit;
uniform float uScale;

float3 rayDirection(float2 p) {
    float2 q = p - uCenter;
    return normalize(uLook * uFocal + uRight * q.x - uUp * q.y);
}

// Breaks up banding in the long dark gradients. Fixed per pixel, so exported frames stay deterministic.
float grain(float2 p) {
    return fract(52.9829189 * fract(dot(floor(p), float2(0.06711056, 0.00583715)))) - 0.5;
}

float3 airColor(float s) {
    float3 dusk = float3(0.93, 0.47, 0.25);
    float3 day = float3(0.36, 0.62, 0.98);
    return mix(dusk, day, smoothstep(-0.06, 0.20, s));
}

float3 glint(float3 n, float3 d) {
    float g = max(dot(reflect(d, n), uSun), 0.0);
    return float3(1.0, 0.90, 0.74) * (0.15 * pow(g, 60.0) + 0.05 * pow(g, 10.0));
}
"""

    /** Needs `ground` defined before it: the colour of the Earth where the camera ray meets it. */
    private const val SPHERE = """
half4 main(float2 p) {
    float3 d = rayDirection(p);
    float b = dot(uEye, d);
    float disc = b * b - uTangent2;
    float h = sqrt(max(1.0 - disc, 0.0));
    float cover = b < 0.0 ? clamp(0.5 + disc / (1.0 + h) * uFocal / max(-b, 1e-4), 0.0, 1.0) : 0.0;

    // Air glow just outside the limb: dense at the surface, thinning exponentially.
    float altitude = b < 0.0 ? max(h - 1.0, 0.0) : length(uEye) - 1.0;
    float3 closest = normalize(uEye + d * max(-b, 0.0));
    float s = uSunlit > 0.5 ? dot(closest, uSun) : 1.0;
    float lit = smoothstep(-0.30, 0.25, s);
    float thickness = 0.015 * uScale;
    float air = 0.62 * exp(-altitude / thickness) + 0.20 * exp(-altitude / (thickness * 3.6));
    float3 glow = airColor(s) * air * mix(0.10, 1.0, lit);

    float3 n = normalize(uEye + d * (-b - sqrt(max(disc, 0.0))));
    float mu = clamp(dot(n, -d), 0.0, 1.0);
    float haloAlpha = max(glow.r, max(glow.g, glow.b));
    float4 halo = float4(glow, haloAlpha);
    float4 color = mix(halo, float4(cover > 0.0 ? ground(n, d, mu) : float3(0.0), 1.0), cover);
    color.rgb += grain(p) / 255.0 * color.a;
    return half4(clamp(color, 0.0, 1.0));
}
"""

    /** Space side: the ocean sphere and the atmosphere outside the limb. Land is drawn on top. */
    const val SURFACE = RAY + """
uniform float3 uOceanDeep;
uniform float3 uOceanShelf;

float3 ground(float3 n, float3 d, float mu) {
    float3 ocean = mix(uOceanShelf, uOceanDeep, smoothstep(0.0, 0.95, mu));
    return uSunlit > 0.5 ? ocean + glint(n, d) : ocean;
}
""" + SPHERE

    /** Same sphere and air, with NASA pictures as the ground. Lights itself, because city lights appear only at night. */
    const val IMAGERY = RAY + """
uniform shader uDay;
uniform shader uDayFar;
uniform shader uLights;
uniform shader uLightsFar;
uniform float2 uDaySize;
uniform float2 uLightsSize;
uniform float uDayBlend;
uniform float uLightsBlend;
uniform float uAlwaysNight;

float3 ground(float3 n, float3 d, float mu) {
    float2 at = float2(atan(n.y, n.x) * 0.15915494 + 0.5, 0.5 - asin(clamp(n.z, -1.0, 1.0)) * 0.31830989);
    float3 day = mix(uDay.eval(at * uDaySize).rgb, uDayFar.eval(at * uDaySize * 0.5).rgb, uDayBlend);
    float light = mix(uLights.eval(at * uLightsSize).a, uLightsFar.eval(at * uLightsSize * 0.5).a, uLightsBlend);
    float luma = dot(day, float3(0.30, 0.59, 0.11));
    float water = smoothstep(0.02, 0.12, day.b - max(day.r, day.g));
    // Calmer and a little lighter than the original, so routes stay the strongest thing on the picture.
    day = mix(float3(luma), day, 0.84);
    day = day * 1.06 + float3(0.010, 0.016, 0.026);
    float3 moonlit = mix(float3(luma), day, 0.35) * float3(0.10, 0.13, 0.20) + float3(0.012, 0.018, 0.034);
    float3 city = float3(1.0, 0.79, 0.50) * light + float3(1.0, 0.94, 0.82) * light * light * 0.55;
    if (uAlwaysNight > 0.5) return moonlit * 1.5 + city;
    if (uSunlit < 0.5) return day;
    float s = dot(n, uSun);
    float sunlight = smoothstep(-0.12, 0.30, s);
    float3 lit = day * mix(0.62, 1.0, smoothstep(0.0, 0.7, s)) + glint(n, d) * water;
    return mix(moonlit, lit, sunlight) + city * (1.0 - smoothstep(-0.14, 0.02, s));
}
""" + SPHERE

    /** Light side: drawn over land and ocean together. Darkens the night, warms the terminator, adds aerial haze. */
    const val LIGHT = RAY + """
uniform float3 uNight;
uniform float uShade;
uniform float uHaze;

half4 main(float2 p) {
    float3 d = rayDirection(p);
    float b = dot(uEye, d);
    float disc = b * b - uTangent2;
    float h = sqrt(max(1.0 - disc, 0.0));
    float cover = b < 0.0 ? clamp(0.5 + disc / (1.0 + h) * uFocal / max(-b, 1e-4), 0.0, 1.0) : 0.0;
    if (cover <= 0.0) return half4(0.0);

    float3 n = normalize(uEye + d * (-b - sqrt(max(disc, 0.0))));
    float mu = clamp(dot(n, -d), 0.0, 1.0);
    float shade;
    float s = 1.0;
    float warm = 0.0;
    if (uSunlit > 0.5) {
        s = dot(n, uSun);
        // Civil, nautical and astronomical twilight end at -6, -12 and -18 degrees of solar altitude.
        float twilight = smoothstep(-0.309, 0.035, s);
        float day = smoothstep(-0.04, 0.55, s);
        shade = 0.76 * (1.0 - twilight) + 0.26 * twilight * (1.0 - day);
        float dusk = (s + 0.01) / 0.075;
        warm = exp(-dusk * dusk);
    } else {
        // Without a trustworthy time the globe is lit from the viewer's upper left: depth, but no claim about the Sun.
        float3 studio = normalize(-uLook + uUp * 0.75 - uRight * 0.65);
        shade = 0.34 * (1.0 - smoothstep(-0.15, 0.95, dot(n, studio)));
    }
    shade *= uShade;
    warm *= mix(0.55, 1.0, uShade);
    float3 rgb = uNight * shade + float3(0.84, 0.46, 0.40) * warm * 0.075;
    float alpha = clamp(shade + warm * 0.075, 0.0, 1.0);

    float rim = pow(1.0 - mu, 3.2);
    float haze = clamp(rim * uHaze * mix(0.14, 1.0, smoothstep(-0.25, 0.25, s)), 0.0, 0.85);
    float3 air = airColor(s) * 0.92;
    rgb = rgb * (1.0 - haze) + air * haze;
    alpha = 1.0 - (1.0 - alpha) * (1.0 - haze);
    rgb += grain(p) / 255.0 * alpha;
    return half4(clamp(float4(min(rgb, float3(alpha)), alpha) * cover, 0.0, 1.0));
}
"""
}
