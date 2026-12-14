@file:Suppress("MagicNumber")

package com.clibeats.presentation.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import androidx.annotation.RequiresApi

internal const val LIQUID_WIDTH_PX = 360
internal const val LIQUID_HEIGHT_PX = 180

private const val LIQUID_GLASS_SHADER = """
    uniform shader backdrop;
    uniform float2 size;
    uniform float lightTheme;
    uniform float opacity;

    float edgeDistance(float2 p) {
        // The launcher clips the host view. This SDF only shapes the optics inside it.
        float2 halfSize = size * 0.5;
        float2 q = abs(p - halfSize) - halfSize + 24.0;
        return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - 24.0;
    }

    float noise(float2 p) {
        float3 h = fract(float3(p.xyx) * 0.1031);
        h += dot(h, h.yzx + 33.33);
        return fract((h.x + h.y) * h.z);
    }

    half4 main(float2 p) {
        float inward = max(0.0, -edgeDistance(p));
        float2 dx = float2(1.0, 0.0);
        float2 dy = float2(0.0, 1.0);
        float2 normal = normalize(float2(
            edgeDistance(p + dx) - edgeDistance(p - dx),
            edgeDistance(p + dy) - edgeDistance(p - dy)
        ) + float2(0.0001));
        float lens = (1.0 - smoothstep(0.0, 26.0, inward)) * smoothstep(0.0, 5.0, inward);
        float2 bend = normal * 14.0 * lens * lens;
        float2 pos = clamp(p - bend, float2(1.0), size - 1.0);
        float3 rgb = float3(
            backdrop.eval(clamp(pos - bend * 0.12, float2(1.0), size - 1.0)).r,
            backdrop.eval(pos).g,
            backdrop.eval(clamp(pos + bend * 0.12, float2(1.0), size - 1.0)).b
        );
        float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
        rgb = clamp(mix(float3(luma), rgb, 1.4), 0.0, 1.0);
        // Compress the lightness range under the text while keeping the artwork's hue.
        rgb = mix(0.035 + 0.21 * rgb, 0.84 + 0.14 * rgb, lightTheme);

        float light = dot(normal, float2(-0.7071, -0.7071));
        float nearEdge = 1.0 - smoothstep(0.0, 10.0, inward);
        float rim = 1.0 - smoothstep(0.0, 1.8, inward);
        float highlight = max(light, 0.0) * (nearEdge * 0.09 + rim * 0.24);
        float shade = max(-light, 0.0) * nearEdge * 0.11;
        float dither = (noise(p) - noise(p + float2(19.0, 37.0))) / 255.0;
        rgb = clamp(rgb + highlight - shade + dither, 0.0, 1.0);
        return half4(rgb * opacity, opacity);
    }
"""

/** Renders artwork and palette refraction off the main thread for a single cached widget backdrop. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object WidgetLiquidGlassRenderer {
    fun render(
        source: Bitmap,
        lightTheme: Boolean,
        opacity: Float,
    ): Bitmap? {
        val usage = HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT
        val images = ImageReader.newInstance(LIQUID_WIDTH_PX, LIQUID_HEIGHT_PX, PixelFormat.RGBA_8888, 1, usage)
        return images.use { reader ->
            val renderer = HardwareRenderer()
            try {
                val node = buildNode(source, lightTheme, opacity)
                renderer.setSurface(reader.surface)
                renderer.setContentRoot(node)
                renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
                copyFrame(reader)
            } finally {
                renderer.destroy()
            }
        }
    }

    private fun buildNode(
        source: Bitmap,
        lightTheme: Boolean,
        opacity: Float,
    ): RenderNode {
        val shader =
            RuntimeShader(LIQUID_GLASS_SHADER).apply {
                setFloatUniform("size", LIQUID_WIDTH_PX.toFloat(), LIQUID_HEIGHT_PX.toFloat())
                setFloatUniform("lightTheme", if (lightTheme) 1f else 0f)
                setFloatUniform("opacity", opacity)
            }
        val glass = RenderEffect.createRuntimeShaderEffect(shader, "backdrop")
        val blur = RenderEffect.createBlurEffect(26f, 26f, Shader.TileMode.MIRROR)
        return RenderNode("CliBeatsWidgetGlass").apply {
            setPosition(0, 0, LIQUID_WIDTH_PX, LIQUID_HEIGHT_PX)
            setRenderEffect(RenderEffect.createChainEffect(glass, blur))
            val canvas: Canvas = beginRecording()
            try {
                val bounds = Rect(0, 0, LIQUID_WIDTH_PX, LIQUID_HEIGHT_PX)
                canvas.drawBitmap(source, null, bounds, Paint(Paint.FILTER_BITMAP_FLAG))
            } finally {
                endRecording()
            }
        }
    }

    private fun copyFrame(reader: ImageReader): Bitmap? =
        reader.acquireNextImage()?.use { image ->
            image.hardwareBuffer?.use { buffer ->
                val wrapped = Bitmap.wrapHardwareBuffer(buffer, null) ?: return null
                try {
                    wrapped.copy(Bitmap.Config.ARGB_8888, false)
                } finally {
                    wrapped.recycle()
                }
            }
        }
}
