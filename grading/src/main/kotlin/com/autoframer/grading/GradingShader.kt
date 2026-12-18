package com.autoframer.grading

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import com.autoframer.core.lut.Lut3D
import com.autoframer.core.lut.LutPacking

/**
 * AGSL grading shader (API 33+, "Android 13+"): the same source is used for
 * live preview (RenderEffect) and full-resolution export (Paint.shader), so
 * preview and export match pixel-for-pixel on the same device.
 *
 * The 3D LUT is packed into a 2D tiled texture (see core LutPacking) because
 * AGSL cannot sample 3D textures. Film grain uses a classic float hash —
 * deterministic per device for a given seed (note: decorative, not bit-identical
 * to the CPU exporter's integer hash).
 */
object GradingShader {

    const val SOURCE: String = """
uniform shader input;
uniform shader lutTexture;
uniform float lutSize;
uniform float grainStrength;
uniform float seed;

half4 main(float2 fragCoord) {
    half4 c = input.eval(fragCoord);
    float3 rgb = float3(c.rgb);

    // --- packed-3D-LUT lookup (tile per blue level) ---
    float s = lutSize;
    float r = clamp(rgb.r, 0.0, 1.0);
    float g = clamp(rgb.g, 0.0, 1.0);
    float b = clamp(rgb.b, 0.0, 1.0);
    float bScaled = b * (s - 1.0);
    float tile = floor(bScaled);
    float tileFrac = bScaled - tile;
    float x = r * (s - 1.0);
    float y = g * (s - 1.0);
    float texW = s * s;
    float2 uv0 = float2((tile * s + x + 0.5) / texW, (y + 0.5) / s);
    float2 uv1 = float2(((tile + 1.0) * s + x + 0.5) / texW, (y + 0.5) / s);
    float3 g0 = float3(lutTexture.eval(uv0 * float2(texW, s)));
    float3 g1 = float3(lutTexture.eval(uv1 * float2(texW, s)));
    rgb = clamp(mix(g0, g1, tileFrac), 0.0, 1.0);

    // --- deterministic film grain (float hash, seeded) ---
    if (grainStrength > 0.0) {
        float h = fract(sin(dot(fragCoord, float2(12.9898, 78.233)) + seed) * 43758.5453);
        float v = rgb.g;
        float mid = 4.0 * v * (1.0 - v);
        float3 delta = float3((h - 0.5)) * grainStrength * (48.0 / 255.0) * mid;
        rgb = clamp(rgb + delta, 0.0, 1.0);
    }

    return half4(half3(rgb), c.a);
}
"""

    /** Bitmap of the packed LUT texture (width size², height size). */
    fun lutTextureBitmap(lut: Lut3D): Bitmap {
        val s = lut.size
        val pixels = LutPacking.packToArgb(lut)
        return Bitmap.createBitmap(pixels, s * s, s, Bitmap.Config.ARGB_8888)
    }

    @RequiresApi(33)
    fun create(lut: Lut3D, grainStrength: Float, seed: Int): RuntimeShader {
        val shader = RuntimeShader(SOURCE)
        val texture = lutTextureBitmap(lut)
        shader.setInputBuffer("lutTexture", BitmapShader(texture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
        shader.setFloatUniform("lutSize", lut.size.toFloat())
        shader.setFloatUniform("grainStrength", grainStrength)
        shader.setFloatUniform("seed", seed.toFloat())
        return shader
    }

    fun isAgslSupported(): Boolean = Build.VERSION.SDK_INT >= 33

    /** Paint with the grading shader bound to the source bitmap (export path). */
    @RequiresApi(33)
    fun exportPaint(lut: Lut3D, grainStrength: Float, seed: Int, source: Bitmap): Paint {
        val shader = create(lut, grainStrength, seed)
        shader.setInputBuffer("input", BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
        return Paint().apply { this.shader = shader }
    }
}
