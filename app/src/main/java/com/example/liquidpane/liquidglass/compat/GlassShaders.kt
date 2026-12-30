package com.example.liquidpane.liquidglass.compat

internal data class ShaderProgramSpec(
    val name: String,
    val fragmentSource: String,
    val uniforms: List<String>
)

internal object GlassShaders {
    const val tapPairs = 6

    private fun unrolledConstantTapSamples(): String = buildString {
        for (index in 0 until tapPairs) {
            append(
                """
            vec2 tap$index = uTaps[$index];
            if (tap$index.y > 0.0) {
                vec2 offset$index = tap$index.x * uDirection / uTextureSize;
                result += (sampleBlur(vUv - offset$index) + sampleBlur(vUv + offset$index)) * tap$index.y;
            }
"""
            )
        }
    }

    private const val precision = """
        #ifdef GL_FRAGMENT_PRECISION_HIGH
        precision highp float;
        #else
        precision mediump float;
        #endif
    """

    // 屏幕坐标以左上角为原点，帧缓冲纹理坐标以左下角为原点。
    private const val mirrorSampling = """
        vec2 mirroredPosition(vec2 position, vec4 rect) {
            vec2 size = rect.zw;
            vec2 relative = position - rect.xy;
            vec2 reflected = size - abs(mod(relative, 2.0 * size) - size);
            vec2 inset = min(vec2(0.5), 0.5 * size);
            return rect.xy + clamp(reflected, inset, size - inset);
        }

        vec2 textureUv(vec2 position, vec2 size) {
            vec2 uv = position / size;
            return vec2(uv.x, 1.0 - uv.y);
        }

        vec2 clampToTexelCenters(vec2 uv, vec2 size) {
            vec2 inset = 0.5 / size;
            return clamp(uv, inset, 1.0 - inset);
        }
    """

    const val quadVertex = """
        $precision
        attribute highp vec2 aPosition;
        attribute vec2 aUv;
        varying vec2 vUv;

        void main() {
            gl_Position = vec4(aPosition, 0.0, 1.0);
            vUv = aUv;
        }
    """

    const val textureFragment = """
        $precision
        uniform sampler2D uTexture;
        varying vec2 vUv;

        void main() {
            gl_FragColor = vec4(texture2D(uTexture, vUv).rgb, 1.0);
        }
    """

    private const val blurKernel = """
        uniform float uCenterWeight;
        // 每项是一个双线性采样位置及单侧权重，另一侧使用其相反偏移。
        uniform vec2 uTaps[$tapPairs];
    """

    const val blurSourceFragment = """
        $precision
        uniform sampler2D uTexture;
        uniform vec2 uViewSize;
        uniform vec4 uRoi;
        uniform vec4 uMirror;
        uniform float uTapOffset;
        varying vec2 vUv;
        $mirrorSampling

        vec3 sampleScene(vec2 position) {
            vec2 reflected = mirroredPosition(position, uMirror);
            vec2 screen = mirroredPosition(reflected, vec4(vec2(0.0), uViewSize));
            return texture2D(uTexture, textureUv(screen, uViewSize)).rgb;
        }

        void main() {
            vec2 position = uRoi.xy + vec2(vUv.x, 1.0 - vUv.y) * uRoi.zw;
            vec3 result;
            if (uTapOffset > 0.0) {
                // 四次双线性采样覆盖一个 4×4 的原始像素块。
                result = 0.25 * (
                    sampleScene(position + vec2(-uTapOffset, -uTapOffset)) +
                    sampleScene(position + vec2( uTapOffset, -uTapOffset)) +
                    sampleScene(position + vec2(-uTapOffset,  uTapOffset)) +
                    sampleScene(position + vec2( uTapOffset,  uTapOffset))
                );
            } else {
                result = sampleScene(position);
            }
            gl_FragColor = vec4(result, 1.0);
        }
    """

    val gaussianBlurFragment: String = """
        $precision
        uniform sampler2D uTexture;
        uniform vec2 uTextureSize;
        uniform vec2 uDirection;
        varying vec2 vUv;
        $blurKernel
        $mirrorSampling

        vec3 sampleBlur(vec2 uv) {
            return texture2D(uTexture, clampToTexelCenters(uv, uTextureSize)).rgb;
        }

        void main() {
            vec3 result = sampleBlur(vUv) * uCenterWeight;
${unrolledConstantTapSamples()}
            gl_FragColor = vec4(result, 1.0);
        }
    """

    const val lensFragment = """
        $precision
        uniform sampler2D uTexture;
        uniform vec2 uViewSize;
        uniform vec2 uTextureSize;
        uniform vec4 uRect;
        uniform vec4 uMirror;
        uniform vec4 uRoi;
        uniform vec4 uOptics; // 圆角半径、折射带宽、最大位移、色散强度
        uniform vec4 uStyle; // 深度开关、饱和度、亮度偏移、直接使用背景纹理
        uniform vec4 uTint; // 染色 RGB 和有效透明度
        uniform vec2 uRim; // 内描边宽度及高光强度
        $mirrorSampling

        vec3 sampleBackdrop(vec2 position) {
            vec2 reflected = mirroredPosition(position, uMirror);
            if (uStyle.w > 0.5) {
                reflected = mirroredPosition(reflected, vec4(vec2(0.0), uViewSize));
            }
            vec2 uv = textureUv(reflected - uRoi.xy, uRoi.zw);
            return texture2D(uTexture, clampToTexelCenters(uv, uTextureSize)).rgb;
        }

        // 先缩放再计算长度，避免只支持 mediump 的设备在平方较大像素坐标时溢出。
        float pixelLength(vec2 position) {
            float scale = max(max(abs(position.x), abs(position.y)), 0.0001);
            return scale * length(position / scale);
        }

        float rimRamp(vec2 local) {
            float scale = max(uRect.z, uRect.w);
            vec2 diagonal = uRect.zw / scale;
            float t = clamp(dot(local / scale, diagonal) / dot(diagonal, diagonal), 0.0, 1.0);
            if (t < 0.30) return mix(1.0, 0.28, t / 0.30);
            if (t < 0.56) return mix(0.28, 0.08, (t - 0.30) / 0.26);
            if (t < 0.83) return mix(0.08, 0.62, (t - 0.56) / 0.27);
            return mix(0.62, 0.8, (t - 0.83) / 0.17);
        }

        void main() {
            vec2 position = vec2(gl_FragCoord.x, uViewSize.y - gl_FragCoord.y);
            vec2 local = position - uRect.xy;
            vec2 halfSize = 0.5 * uRect.zw;
            vec2 centered = local - halfSize;
            vec2 corner = abs(centered) - (halfSize - uOptics.x);
            vec2 outside = max(corner, 0.0);
            float outsideLength = pixelLength(outside);
            float distance = outsideLength + min(max(corner.x, corner.y), 0.0) - uOptics.x;
            float coverage = 1.0 - smoothstep(-0.65, 0.65, distance);
            if (coverage <= 0.0) {
                discard;
            }

            vec3 color;
            if (uOptics.y > 0.0 && uOptics.z != 0.0 && -distance < uOptics.y) {
                float horizontal = step(corner.y, corner.x);
                vec2 normal = outsideLength > 0.0
                    ? outside / outsideLength
                    : vec2(horizontal, 1.0 - horizontal);
                normal *= sign(centered);
                vec2 radial = centered / max(pixelLength(centered), 0.0001);
                vec2 direction = normal + uStyle.x * radial;
                float edge = 1.0 - max(-distance, 0.0) / uOptics.y;
                float bend = uOptics.z * smoothstep(0.0, 1.0, edge);
                vec2 shift = bend * (direction / max(length(direction), 0.0001));
                color = sampleBackdrop(position + shift);
                if (uOptics.w > 0.0) {
                    color.r = sampleBackdrop(position + shift * (1.0 - uOptics.w)).r;
                    color.b = sampleBackdrop(position + shift * (1.0 + uOptics.w)).b;
                }
            } else {
                color = sampleBackdrop(position);
            }

            float luminance = dot(color, vec3(0.213, 0.715, 0.072));
            color = clamp(mix(vec3(luminance), color, uStyle.y) + uStyle.z, 0.0, 1.0);
            color = mix(color, uTint.rgb, uTint.a);
            if (uRim.x > 0.0 && uRim.y > 0.0 && min(uRect.z, uRect.w) > uRim.x) {
                float innerEdge = smoothstep(-0.65, 0.65, distance + uRim.x);
                color = mix(color, vec3(1.0), innerEdge * uRim.y * rimRamp(local));
            }
            gl_FragColor = vec4(color * coverage, coverage);
        }
    """

    val copyProgram = ShaderProgramSpec("copy", textureFragment, emptyList())
    val downsampleProgram = ShaderProgramSpec(
        "downsample", blurSourceFragment, listOf("uViewSize", "uRoi", "uMirror", "uTapOffset")
    )
    val gaussianProgram = ShaderProgramSpec(
        "gaussian", gaussianBlurFragment, listOf("uTextureSize", "uDirection", "uCenterWeight", "uTaps[0]")
    )
    val lensProgram = ShaderProgramSpec(
        "lens",
        lensFragment,
        listOf("uViewSize", "uRect", "uMirror", "uRoi", "uTextureSize", "uOptics", "uStyle", "uTint", "uRim")
    )
    val allPrograms: List<ShaderProgramSpec> = listOf(
        copyProgram, downsampleProgram, gaussianProgram, lensProgram
    )
}
