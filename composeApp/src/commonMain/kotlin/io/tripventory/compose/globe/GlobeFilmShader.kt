package io.tripventory.compose.globe

/**
 * The Earth of the Travel film: NASA's ground by day, city lights by night, and the air between them. Staged like a film set: the
 * light follows the camera and says nothing about the hour of a journey. The flight maps keep [GlobeShaders], whose Sun is real.
 */
internal object GlobeFilmShader {
    const val SOURCE = """
uniform float3 uEye;
uniform float3 uLook;
uniform float3 uRight;
uniform float3 uUp;
uniform float3 uSun;
uniform float2 uCenter;
uniform float uFocal;
uniform float uTangent2;
uniform float uScale;
uniform shader uDay;
uniform shader uDayFar;
uniform shader uLights;
uniform shader uLightsFar;
uniform shader uBloom;
uniform shader uFine;
uniform float2 uDaySize;
uniform float2 uLightsSize;
uniform float2 uBloomSize;
uniform float uDayBlend;
uniform float uLightsBlend;
uniform float2 uFineWhole;
uniform float4 uFineBox;
uniform float uFineShare;
uniform float uExposure;
uniform float3 uSunlight;
uniform float3 uAir;

float3 rayDirection(float2 p) {
    float2 q = p - uCenter;
    return normalize(uLook * uFocal + uRight * q.x - uUp * q.y);
}

float grain(float2 p) {
    return fract(52.9829189 * fract(dot(floor(p), float2(0.06711056, 0.00583715)))) - 0.5;
}

// Colour of the air by the height of the Sun: night blue, violet, ember, then the clear air of the day.
float3 airColor(float s) {
    float3 c = mix(float3(0.05, 0.10, 0.34), float3(0.36, 0.22, 0.72), smoothstep(-0.32, -0.12, s));
    c = mix(c, float3(1.00, 0.50, 0.30), smoothstep(-0.13, -0.01, s));
    return mix(c, uAir, smoothstep(0.00, 0.20, s));
}

float3 ground(float3 n, float3 d, float mu) {
    float2 at = float2(atan(n.y, n.x) * 0.15915494 + 0.5, 0.5 - asin(clamp(n.z, -1.0, 1.0)) * 0.31830989);
    float3 day = mix(uDay.eval(at * uDaySize).rgb, uDayFar.eval(at * uDaySize * 0.5).rgb, uDayBlend);
    float light = mix(uLights.eval(at * uLightsSize).a, uLightsFar.eval(at * uLightsSize * 0.5).a, uLightsBlend);
    float bloom = uBloom.eval(at * uBloomSize).a;
    if (uFineShare > 0.0) {
        // Sharper lights around the subject, blended away at their edge and where the ground leans away from the camera.
        float2 f = at * uFineWhole - uFineBox.xy;
        f.x -= floor(f.x / uFineWhole.x) * uFineWhole.x;
        float2 e = min(f, uFineBox.zw - f) / 140.0;
        light = mix(light, uFine.eval(f).a, uFineShare * clamp(min(e.x, e.y), 0.0, 1.0) * smoothstep(0.12, 0.40, mu));
    }
    float luma = dot(day, float3(0.30, 0.59, 0.11));
    float water = smoothstep(0.02, 0.12, day.b - max(day.r, day.g));
    float s = dot(n, uSun);
    float3 sea = float3(0.012, 0.070, 0.175) + day * float3(0.25, 0.55, 0.75);
    float3 land = mix(float3(luma), day, 1.12) * 1.12;
    float3 surface = mix(land, sea, water);
    float sunlight = smoothstep(-0.05, 0.55, s);
    float g = max(dot(reflect(d, n), uSun), 0.0);
    float3 lit = surface * (0.03 + 1.10 * sunlight) + float3(1.0, 0.86, 0.66) * water * (0.55 * pow(g, 90.0) + 0.16 * pow(g, 14.0));
    float ember = exp(-(s - 0.06) * (s - 0.06) / 0.0049);
    lit = mix(lit, lit * float3(1.45, 0.88, 0.66), ember * 0.55);
    // More light without burning out what is bright already.
    lit *= uSunlight;
    lit = lit * uExposure / (1.0 + lit * (uExposure - 1.0));
    // Moonlight: enough to read coasts and mountains, never enough to look like day.
    float3 moon = mix(pow(luma, 1.25) * float3(0.17, 0.22, 0.34) + float3(0.015, 0.021, 0.042), float3(0.006, 0.016, 0.042), water);
    float3 city = float3(1.00, 0.70, 0.36) * light * 0.95 + float3(1.0, 0.95, 0.86) * light * light * 0.75 + float3(1.0, 0.50, 0.18) * bloom * 0.42;
    float dayness = smoothstep(-0.07, 0.10, s);
    return mix(moon + city, lit, dayness);
}

half4 main(float2 p) {
    float3 d = rayDirection(p);
    float b = dot(uEye, d);
    float disc = b * b - uTangent2;
    float h = sqrt(max(1.0 - disc, 0.0));
    float cover = b < 0.0 ? clamp(0.5 + disc / (1.0 + h) * uFocal / max(-b, 1e-4), 0.0, 1.0) : 0.0;
    float altitude = b < 0.0 ? max(h - 1.0, 0.0) : length(uEye) - 1.0;
    float3 closest = normalize(uEye + d * max(-b, 0.0));
    float s = dot(closest, uSun);
    float t = 0.010 * uScale;
    // A crisp bright line at the limb inside two softer veils.
    float air = 1.05 * exp(-altitude / t) + 0.36 * exp(-altitude / (t * 4.0)) + 0.11 * exp(-altitude / (t * 14.0));
    float strength = 0.20 + 0.80 * smoothstep(-0.34, 0.12, s);
    // Light that travels through the air towards the camera: the reason why a sunrise seen from orbit burns.
    float ahead = max(dot(d, uSun), 0.0);
    float forward = pow(ahead, 9.0);
    float3 glow = airColor(s) * air * strength * (1.0 + 1.6 * forward);
    glow += float3(1.0, 0.72, 0.45) * forward * exp(-altitude / (t * 5.0)) * 0.9 * smoothstep(-0.30, 0.0, s);
    float3 flare = float3(1.0, 0.93, 0.84) * (1.6 * pow(ahead, 9000.0) + 0.65 * pow(ahead, 700.0)) + float3(1.0, 0.62, 0.36) * 0.30 * pow(ahead, 70.0) + float3(0.42, 0.36, 1.0) * 0.12 * pow(ahead, 12.0);

    float3 n = normalize(uEye + d * (-b - sqrt(max(disc, 0.0))));
    float mu = clamp(dot(n, -d), 0.0, 1.0);
    float3 sky = glow + flare;
    float4 halo = float4(sky, max(sky.r, max(sky.g, sky.b)));
    float3 earth = float3(0.0);
    if (cover > 0.0) {
        earth = ground(n, d, mu);
        float sn = dot(n, uSun);
        float rim = pow(1.0 - mu, 3.4);
        float veil = clamp(rim * (0.16 + 0.92 * smoothstep(-0.30, 0.18, sn)), 0.0, 0.94);
        earth = mix(earth, airColor(sn) * (1.0 + 1.2 * forward), veil);
        earth += flare * 0.35;
    }
    float4 color = mix(halo, float4(earth, 1.0), cover);
    color.rgb += grain(p) * 1.6 / 255.0 * max(color.a, 0.15);
    color = clamp(color, 0.0, 1.0);
    color.rgb = min(color.rgb, float3(color.a));
    return half4(color);
}
"""
}
