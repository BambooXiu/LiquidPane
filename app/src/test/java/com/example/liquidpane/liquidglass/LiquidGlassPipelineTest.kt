package com.example.liquidpane.liquidglass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LiquidGlassPipelineTest {
    @Test
    fun refractionOwnsColorStageInsteadOfChainingExternalColorMatrix() {
        val pipeline = planGlassRenderPipeline(
            hasRefraction = true,
            blurRadiusPx = 24f,
            mirrorAtBounds = true,
            saturation = 1.38f,
            brightness = 0.2f
        )

        assertEquals(24f, pipeline.blurRadiusPx, 0f)
        assertTrue(pipeline.mirrorAtBounds)
        assertEquals(
            GlassColorStage.RefractionShader(saturation = 1.38f, brightness = 0.2f),
            pipeline.colorStage
        )
    }

    @Test
    fun refractionWithNeutralColorControlsStillOwnsColorStage() {
        val pipeline = planGlassRenderPipeline(
            hasRefraction = true,
            blurRadiusPx = 0f,
            mirrorAtBounds = false,
            saturation = 1f,
            brightness = 0f
        )

        assertEquals(
            GlassColorStage.RefractionShader(saturation = 1f, brightness = 0f),
            pipeline.colorStage
        )
    }

    @Test
    fun externalColorMatrixRunsOnlyWhenRefractionIsAbsentAndColorChanges() {
        assertEquals(
            GlassColorStage.ExternalColorMatrix(saturation = 1.38f, brightness = 0f),
            planGlassRenderPipeline(
                hasRefraction = false,
                blurRadiusPx = 12f,
                mirrorAtBounds = false,
                saturation = 1.38f,
                brightness = 0f
            ).colorStage
        )
        assertEquals(
            GlassColorStage.ExternalColorMatrix(saturation = 1f, brightness = -0.1f),
            planGlassRenderPipeline(
                hasRefraction = false,
                blurRadiusPx = 12f,
                mirrorAtBounds = false,
                saturation = 1f,
                brightness = -0.1f
            ).colorStage
        )
        assertEquals(
            GlassColorStage.None,
            planGlassRenderPipeline(
                hasRefraction = false,
                blurRadiusPx = -4f,
                mirrorAtBounds = false,
                saturation = 1f,
                brightness = 0f
            ).let {
                assertEquals(0f, it.blurRadiusPx, 0f)
                it.colorStage
            }
        )
    }

    @Test
    fun privateAgslRefractionShaderMatchesUniformBindingsAndAppliesColorBeforeCoverage() {
        val liquidGlassKt = loadLiquidGlassSource()
        val binding = extractAgslBinding(liquidGlassKt)

        assertTrue(
            "Keep ${binding.constantName} private in LiquidGlass.kt; validate it statically instead of widening visibility for tests.",
            binding.isPrivate
        )
        val errors = validateAgslRefractionShader(
            shaderSource = binding.shaderSource,
            boundFloatUniforms = binding.boundFloatUniforms,
            boundChildShader = binding.boundChildShader
        )
        assertEquals(emptyList<String>(), errors)
    }

    @Test
    fun validatorRejectsPreFixShaderWithoutInShaderColorControls() {
        val legacyShader = """
            uniform shader content;
            uniform float2 glassSize;
            uniform float sampleInset;
            uniform float cornerRadius;
            uniform float refractionHeight;
            uniform float refractionAmount;
            uniform float depthEffect;
            uniform float dispersionStrength;
            uniform float mirrorBackdropAtBounds;

            half4 main(float2 coord) {
                float coverage = 1.0 - smoothstep(-0.65, 0.65, coord.x);
                if (coverage <= 0.0) {
                    return half4(0.0);
                }
                return content.eval(coord) * half(coverage);
            }
        """.trimIndent()

        val errors = validateAgslRefractionShader(
            shaderSource = legacyShader,
            boundFloatUniforms = setOf(
                "glassSize", "sampleInset", "cornerRadius", "refractionHeight",
                "refractionAmount", "depthEffect", "dispersionStrength", "mirrorBackdropAtBounds"
            ),
            boundChildShader = "content"
        )

        assertTrue(
            "Expected validator to reject legacy shader lacking in-shader color controls, got: $errors",
            errors.any { it.contains("saturationBoost") || it.contains("brightnessBoost") }
        )
    }

    @Test
    fun validatorRejectsBrightnessAppliedAfterCoverageMasking() {
        val postCoverageAdditive = """
            uniform shader content;
            uniform float saturationBoost;
            uniform float brightnessBoost;

            half4 main(float2 coord) {
                float coverage = 1.0 - smoothstep(-0.65, 0.65, coord.x);
                if (coverage <= 0.0) {
                    return half4(0.0);
                }
                half4 sampled = content.eval(coord);
                half luminance = dot(sampled.rgb, half3(0.213, 0.715, 0.072));
                half3 sat = mix(half3(luminance), sampled.rgb, half(saturationBoost));
                return half4(sat * sampled.a, sampled.a) * half(coverage) + half4(half3(brightnessBoost), 0.0);
            }
        """.trimIndent()

        val postCoverageHelper = """
            uniform shader content;
            uniform float saturationBoost;
            uniform float brightnessBoost;

            half3 adjust(half3 rgb) {
                half luma = dot(rgb, half3(0.213, 0.715, 0.072));
                return clamp(mix(half3(luma), rgb, half(saturationBoost)) + half(brightnessBoost), half3(0.0), half3(1.0));
            }

            half4 main(float2 coord) {
                float coverage = 1.0 - smoothstep(-0.65, 0.65, coord.x);
                if (coverage <= 0.0) {
                    return half4(0.0);
                }
                half4 masked = content.eval(coord) * half(coverage);
                return half4(adjust(masked.rgb), masked.a);
            }
        """.trimIndent()

        val additiveErrors = validateAgslRefractionShader(
            postCoverageAdditive,
            boundFloatUniforms = setOf("saturationBoost", "brightnessBoost"),
            boundChildShader = "content"
        )
        val helperErrors = validateAgslRefractionShader(
            postCoverageHelper,
            boundFloatUniforms = setOf("saturationBoost", "brightnessBoost"),
            boundChildShader = "content"
        )

        assertTrue("Expected additive post-coverage brightness failure, got: $additiveErrors", additiveErrors.isNotEmpty())
        assertTrue("Expected post-coverage helper call failure, got: $helperErrors", helperErrors.isNotEmpty())
    }

    @Test
    fun validatorRejectsBranchBypassingColorControlsAndUniformMismatches() {
        val bypassingBranchShader = """
            uniform shader content;
            uniform float saturationBoost;
            uniform float brightnessBoost;

            half3 grade(half3 rgb) {
                half luma = dot(rgb, half3(0.213, 0.715, 0.072));
                return clamp(mix(half3(luma), rgb, half(saturationBoost)) + half(brightnessBoost), half3(0.0), half3(1.0));
            }

            half4 main(float2 coord) {
                float coverage = 1.0 - smoothstep(-0.65, 0.65, coord.x);
                if (coverage <= 0.0) {
                    return half4(0.0);
                }
                if (coord.x > 0.0) {
                    return content.eval(coord) * half(coverage);
                }
                half4 texel = content.eval(coord);
                half3 graded = grade(texel.rgb);
                return half4(graded * texel.a, texel.a) * half(coverage);
            }
        """.trimIndent()

        val branchErrors = validateAgslRefractionShader(
            bypassingBranchShader,
            boundFloatUniforms = setOf("saturationBoost", "brightnessBoost"),
            boundChildShader = "content"
        )
        assertTrue("Expected unshaded branch failure, got: $branchErrors", branchErrors.isNotEmpty())

        val uniformMismatchErrors = validateAgslRefractionShader(
            bypassingBranchShader,
            boundFloatUniforms = setOf("saturationBoost", "unknownUniform"),
            boundChildShader = "content"
        )
        assertTrue(
            "Expected uniform mismatch details, got: $uniformMismatchErrors",
            uniformMismatchErrors.any { it.contains("brightnessBoost") && it.contains("unknownUniform") }
        )
    }

    @Test
    fun validatorAcceptsRenamedVariablesAndHelperRefactors() {
        val refactoredShader = """
            uniform shader content;
            uniform float saturationBoost;
            uniform float brightnessBoost;

            half3 gradeRgb(half3 rgb) {
                half luma = dot(rgb, half3(0.213, 0.715, 0.072));
                return clamp(mix(half3(luma), rgb, half(saturationBoost)) + half(brightnessBoost), half3(0.0), half3(1.0));
            }

            half4 main(float2 p) {
                float coverage = 1.0 - smoothstep(-0.65, 0.65, p.x);
                if (coverage <= 0.0) return half4(0.0);
                half4 texel = content.eval(p);
                half3 graded = gradeRgb(texel.rgb);
                return half4(graded * texel.a, texel.a) * half(coverage);
            }
        """.trimIndent()

        val errors = validateAgslRefractionShader(
            shaderSource = refactoredShader,
            boundFloatUniforms = setOf("saturationBoost", "brightnessBoost"),
            boundChildShader = "content"
        )
        assertEquals(emptyList<String>(), errors)
    }
}

private data class AgslBinding(
    val constantName: String,
    val isPrivate: Boolean,
    val shaderSource: String,
    val boundFloatUniforms: Set<String>,
    val boundChildShader: String
)

private fun loadLiquidGlassSource(): String {
    val srcRoot = System.getProperty("liquidpane.mainSrcDir")?.let(::File) ?: File("src/main/java")
    val file = File(srcRoot, "com/example/liquidpane/liquidglass/LiquidGlass.kt")
    require(file.isFile) { "Cannot find LiquidGlass.kt at ${file.absolutePath}" }
    return file.readText()
}

private fun extractAgslBinding(kotlinSource: String): AgslBinding {
    val runtimeShaderMatch = Regex("""RuntimeShader\(\s*([A-Za-z_][A-Za-z0-9_]*)\s*\)""")
        .find(kotlinSource)
        ?: error("Expected RuntimeShader(<SHADER_CONST>) in LiquidGlass.kt")
    val constantName = runtimeShaderMatch.groupValues[1]

    val constMatch = Regex(
        """(private|internal|public)?\s*const\s+val\s+${Regex.escape(constantName)}\s*=\s*\"\"\"([\s\S]*?)\"\"\""""
    ).find(kotlinSource)
        ?: error("Expected const val $constantName = \"\"\"...\"\"\" in LiquidGlass.kt")

    val boundFloatUniforms = Regex("""setFloatUniform\(\s*"([^"]+)"\s*,""")
        .findAll(kotlinSource)
        .map { it.groupValues[1] }
        .toSet()

    val childShaderMatch = Regex("""createRuntimeShaderEffect\(\s*shader\s*,\s*"([^"]+)"\s*\)""")
        .find(kotlinSource)
        ?: error("Expected createRuntimeShaderEffect(shader, \"<child>\") in LiquidGlass.kt")

    return AgslBinding(
        constantName = constantName,
        isPrivate = constMatch.groupValues[1] == "private",
        shaderSource = constMatch.groupValues[2],
        boundFloatUniforms = boundFloatUniforms,
        boundChildShader = childShaderMatch.groupValues[1]
    )
}

private data class AgslToken(val text: String, val isIdentifier: Boolean)

private data class AgslFunction(val returnType: String, val name: String, val body: List<AgslToken>)

private fun validateAgslRefractionShader(
    shaderSource: String,
    boundFloatUniforms: Set<String>,
    boundChildShader: String
): List<String> {
    val errors = mutableListOf<String>()
    val tokens = tokenizeAgsl(shaderSource)
    checkBalancedDelimiters(tokens)?.let { return listOf(it) }

    val shaderUniforms = mutableSetOf<String>()
    val floatUniforms = mutableSetOf<String>()
    val functions = mutableMapOf<String, AgslFunction>()

    var index = 0
    while (index < tokens.size) {
        if (tokens[index].text == "uniform" && index + 3 < tokens.size) {
            val type = tokens[index + 1].text
            val name = tokens[index + 2].text
            if (type == "shader") shaderUniforms += name else floatUniforms += name
            while (index < tokens.size && tokens[index].text != ";") index++
            index++
            continue
        }
        if (index + 2 < tokens.size &&
            tokens[index].isIdentifier &&
            tokens[index + 1].isIdentifier &&
            tokens[index + 2].text == "("
        ) {
            val returnType = tokens[index].text
            val name = tokens[index + 1].text
            val closeParen = findMatching(tokens, index + 2, "(", ")")
            if (closeParen + 1 < tokens.size && tokens[closeParen + 1].text == "{") {
                val closeBrace = findMatching(tokens, closeParen + 1, "{", "}")
                functions[name] = AgslFunction(
                    returnType = returnType,
                    name = name,
                    body = tokens.subList(closeParen + 2, closeBrace)
                )
                index = closeBrace + 1
                continue
            }
        }
        index++
    }

    if (boundChildShader !in shaderUniforms) {
        errors += "AGSL shader does not declare uniform shader '$boundChildShader' bound by createRuntimeShaderEffect."
    }
    val missingBindings = floatUniforms - boundFloatUniforms
    val extraBindings = boundFloatUniforms - floatUniforms
    if (missingBindings.isNotEmpty() || extraBindings.isNotEmpty()) {
        errors += "AGSL float uniform mismatch between shader and GlassLens.setFloatUniform: " +
            "unbound in Kotlin=$missingBindings, undeclared in AGSL=$extraBindings."
    }
    for (required in listOf("saturationBoost", "brightnessBoost")) {
        if (required !in floatUniforms) {
            errors += "AGSL refraction shader must declare uniform float '$required' so color controls run inside the shader before coverage masking."
        }
    }

    val main = functions["main"]
    if (main == null) {
        errors += "AGSL shader must define half4 main(float2 ...)."
        return errors
    }

    val colorControlFunctions = functions.values
        .filter { fn ->
            val ids = fn.body.filter { it.isIdentifier }.map { it.text }.toSet()
            "saturationBoost" in ids && "brightnessBoost" in ids
        }
        .map { it.name }
        .toSet()

    val shadeHelpers = functions.values
        .filter { fn ->
            val ids = fn.body.filter { it.isIdentifier }.map { it.text }.toSet()
            fn.name != "main" &&
                (fn.name in colorControlFunctions || ids.any { it in colorControlFunctions }) &&
                "coverage" in ids
        }
        .map { it.name }
        .toSet()

    analyzeMainFlow(main.body, colorControlFunctions, shadeHelpers, errors)
    return errors
}

private fun analyzeMainFlow(
    body: List<AgslToken>,
    colorControlFunctions: Set<String>,
    shadeHelpers: Set<String>,
    errors: MutableList<String>
) {
    var colorAdjusted = false
    var coverageUsedInMath = false
    var sawNonZeroReturn = false

    fun walkBlock(tokens: List<AgslToken>, parentAdjusted: Boolean, parentCoverageUsed: Boolean) {
        var adjusted = parentAdjusted
        var coverageUsed = parentCoverageUsed
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i].text
            when (token) {
                "if" -> {
                    val openParen = i + 1
                    val closeParen = findMatching(tokens, openParen, "(", ")")
                    val condTokens = tokens.subList(openParen + 1, closeParen)
                    val isZeroCoverageGuard = condTokens.map { it.text } == listOf("coverage", "<=", "0.0")
                    val next = closeParen + 1
                    val (thenTokens, afterThen) = readStatementOrBlock(tokens, next)
                    if (!isZeroCoverageGuard) {
                        walkBlock(thenTokens, adjusted, coverageUsed)
                    } else if (!isPureZeroReturn(thenTokens)) {
                        errors += "The 'if (coverage <= 0.0)' guard in main() must return half4(0.0) without applying brightness."
                    }
                    i = afterThen
                    if (i < tokens.size && tokens[i].text == "else") {
                        val (elseTokens, afterElse) = readStatementOrBlock(tokens, i + 1)
                        walkBlock(elseTokens, adjusted, coverageUsed)
                        i = afterElse
                    }
                }
                "return" -> {
                    val semi = findSemicolon(tokens, i + 1)
                    val expr = tokens.subList(i + 1, semi)
                    if (!isZeroHalf4(expr)) {
                        sawNonZeroReturn = true
                        val callsColorFn = expr.any { it.isIdentifier && it.text in colorControlFunctions }
                        val callsShadeHelper = expr.any { it.isIdentifier && it.text in shadeHelpers }
                        val exprUsesColor = adjusted || callsColorFn || callsShadeHelper
                        if (!exprUsesColor) {
                            errors += "Return '${expr.joinToString(" ") { it.text }}' in AGSL main() bypasses color controls. Apply saturationBoost and brightnessBoost before multiplying by coverage."
                        }
                        if (coverageUsed && (callsColorFn || expr.any { it.text == "brightnessBoost" })) {
                            errors += "Return '${expr.joinToString(" ") { it.text }}' applies color controls after coverage was already multiplied. Move color controls before coverage masking."
                        }
                        if (!callsShadeHelper) {
                            if (hasTopLevelAdditiveOp(expr)) {
                                errors += "Return '${expr.joinToString(" ") { it.text }}' has a top-level +/- operation outside coverage masking; apply brightnessBoost inside color controls before multiplying by half(coverage)."
                            }
                            if (!multipliesByCoverage(expr)) {
                                errors += "Return '${expr.joinToString(" ") { it.text }}' must multiply by coverage as its final step so transparent pixels stay at zero."
                            }
                        }
                    }
                    i = semi + 1
                }
                "{" -> {
                    val close = findMatching(tokens, i, "{", "}")
                    walkBlock(tokens.subList(i + 1, close), adjusted, coverageUsed)
                    i = close + 1
                }
                else -> {
                    val semi = findSemicolon(tokens, i)
                    val stmt = tokens.subList(i, semi)
                    val isCoverageDecl = stmt.size >= 2 && stmt[0].text == "float" && stmt[1].text == "coverage"
                    val ids = stmt.filter { it.isIdentifier }.map { it.text }.toSet()
                    val stmtAppliesColor = ids.any { it in colorControlFunctions } ||
                        ("saturationBoost" in ids && "brightnessBoost" in ids)
                    if (stmtAppliesColor) {
                        if (coverageUsed) {
                            errors += "AGSL main() applies color controls after multiplying by coverage. Apply saturationBoost and brightnessBoost before coverage masking."
                        }
                        adjusted = true
                        colorAdjusted = true
                    }
                    if (!isCoverageDecl && "coverage" in ids) {
                        coverageUsed = true
                        coverageUsedInMath = true
                    }
                    i = semi + 1
                }
            }
        }
    }

    walkBlock(body, colorAdjusted, coverageUsedInMath)
    if (!sawNonZeroReturn) {
        errors += "AGSL main() has no shaded return statement."
    }
}

private fun readStatementOrBlock(tokens: List<AgslToken>, start: Int): Pair<List<AgslToken>, Int> {
    if (start >= tokens.size) return emptyList<AgslToken>() to start
    if (tokens[start].text == "{") {
        val close = findMatching(tokens, start, "{", "}")
        return tokens.subList(start + 1, close) to (close + 1)
    }
    val semi = findSemicolon(tokens, start)
    return tokens.subList(start, (semi + 1).coerceAtMost(tokens.size)) to (semi + 1).coerceAtMost(tokens.size)
}

private fun isPureZeroReturn(tokens: List<AgslToken>): Boolean {
    if (tokens.isEmpty() || tokens.first().text != "return") return false
    val semi = findSemicolon(tokens, 1)
    return isZeroHalf4(tokens.subList(1, semi))
}

private fun isZeroHalf4(expr: List<AgslToken>): Boolean {
    val text = expr.map { it.text }
    return text == listOf("half4", "(", "0.0", ")") ||
        text == listOf("half4", "(", "0", ")") ||
        text == listOf("half4", "(", "0.0", ",", "0.0", ",", "0.0", ",", "0.0", ")")
}

private fun hasTopLevelAdditiveOp(expr: List<AgslToken>): Boolean {
    var depth = 0
    for (token in expr) {
        when (token.text) {
            "(", "[" -> depth++
            ")", "]" -> depth--
            "+", "-" -> if (depth == 0) return true
        }
    }
    return false
}

private fun multipliesByCoverage(expr: List<AgslToken>): Boolean {
    var depth = 0
    for (i in expr.indices) {
        when (expr[i].text) {
            "(", "[" -> depth++
            ")", "]" -> depth--
            "*" -> if (depth == 0) {
                val rhs = expr.subList(i + 1, expr.size).map { it.text }
                if (rhs == listOf("coverage") || rhs == listOf("half", "(", "coverage", ")")) {
                    return true
                }
            }
        }
    }
    return false
}

private fun findSemicolon(tokens: List<AgslToken>, start: Int): Int {
    var i = start
    while (i < tokens.size && tokens[i].text != ";") i++
    return i
}

private fun findMatching(tokens: List<AgslToken>, openIndex: Int, open: String, close: String): Int {
    var depth = 0
    for (i in openIndex until tokens.size) {
        when (tokens[i].text) {
            open -> depth++
            close -> {
                depth--
                if (depth == 0) return i
            }
        }
    }
    error("Unbalanced '$open' in AGSL shader")
}

private fun checkBalancedDelimiters(tokens: List<AgslToken>): String? {
    val stack = ArrayDeque<String>()
    val pairs = mapOf(")" to "(", "}" to "{", "]" to "[")
    for (token in tokens) {
        when (token.text) {
            "(", "{", "[" -> stack.addLast(token.text)
            ")", "}", "]" -> {
                if (stack.isEmpty() || stack.removeLast() != pairs[token.text]) {
                    return "Unbalanced delimiter '${token.text}' in AGSL shader."
                }
            }
        }
    }
    return if (stack.isEmpty()) null else "Unclosed delimiter '${stack.last()}' in AGSL shader."
}

private fun tokenizeAgsl(source: String): List<AgslToken> {
    val tokens = mutableListOf<AgslToken>()
    var i = 0
    while (i < source.length) {
        val ch = source[i]
        when {
            ch.isWhitespace() -> i++
            ch == '/' && i + 1 < source.length && source[i + 1] == '/' -> {
                i += 2
                while (i < source.length && source[i] != '\n') i++
            }
            ch == '/' && i + 1 < source.length && source[i + 1] == '*' -> {
                i += 2
                while (i + 1 < source.length && !(source[i] == '*' && source[i + 1] == '/')) i++
                i = (i + 2).coerceAtMost(source.length)
            }
            ch.isLetter() || ch == '_' -> {
                val start = i
                while (i < source.length && (source[i].isLetterOrDigit() || source[i] == '_')) i++
                tokens += AgslToken(source.substring(start, i), isIdentifier = true)
            }
            ch.isDigit() || (ch == '.' && i + 1 < source.length && source[i + 1].isDigit()) -> {
                val start = i
                while (i < source.length && (source[i].isDigit() || source[i] == '.')) i++
                tokens += AgslToken(source.substring(start, i), isIdentifier = false)
            }
            i + 1 < source.length && source.substring(i, i + 2) in setOf("<=", ">=", "==", "!=", "&&", "||", "+=", "-=", "*=", "/=") -> {
                tokens += AgslToken(source.substring(i, i + 2), isIdentifier = false)
                i += 2
            }
            else -> {
                tokens += AgslToken(ch.toString(), isIdentifier = false)
                i++
            }
        }
    }
    return tokens
}
