package com.example.liquidpane.liquidglass.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassShaderSourceTest {
    @Test
    fun allGles2ProgramsPassGlslEs100StaticValidation() {
        for (spec in GlassShaders.allPrograms) {
            val report = validateGlslEs100Program(GlassShaders.quadVertex, spec)
            assertEquals("Program '${spec.name}' failed GLSL ES 1.00 validation", emptyList<String>(), report.errors)
        }
    }

    @Test
    fun gaussianBlurSamplesEveryConfiguredTapWithConstantIndices() {
        val report = validateGlslEs100Program(GlassShaders.quadVertex, GlassShaders.gaussianProgram)

        assertEquals(emptyList<String>(), report.errors)
        assertEquals(GlassShaders.tapPairs, report.uniformArraySizes["uTaps"])
        assertEquals((0 until GlassShaders.tapPairs).toSet(), report.constantSubscripts["uTaps"])
    }

    @Test
    fun validatorRejectsHistoricalLoopIndexedGaussianBlurAndAlternateLoopVariables() {
        val historicalLoop = """
            precision mediump float;
            uniform sampler2D uTexture;
            uniform vec2 uTextureSize;
            uniform vec2 uDirection;
            uniform float uCenterWeight;
            uniform vec2 uTaps[${GlassShaders.tapPairs}];
            varying vec2 vUv;

            void main() {
                vec3 result = texture2D(uTexture, vUv).rgb * uCenterWeight;
                for (int i = 0; i < ${GlassShaders.tapPairs}; i++) {
                    vec2 tap = uTaps[i];
                    vec2 offset = tap.x * uDirection / uTextureSize;
                    result += (texture2D(uTexture, vUv - offset).rgb + texture2D(uTexture, vUv + offset).rgb) * tap.y;
                }
                gl_FragColor = vec4(result, 1.0);
            }
        """.trimIndent()

        val compactAlternateVarLoop = historicalLoop
            .replace("for (int i = 0; i < ${GlassShaders.tapPairs}; i++)", "for(int k=0;k<${GlassShaders.tapPairs};k++)")
            .replace("uTaps[i]", "uTaps[k]")

        for (shader in listOf(historicalLoop, compactAlternateVarLoop)) {
            val report = validateGlslEs100Program(
                GlassShaders.quadVertex,
                GlassShaders.gaussianProgram.copy(fragmentSource = shader)
            )
            assertTrue(
                "Expected non-constant fragment array index error, got: ${report.errors}",
                report.errors.any { it.contains("non-constant") && it.contains("uTaps") }
            )
        }
    }

    @Test
    fun validatorRejectsOutOfBoundsAndMissingGaussianTaps() {
        val outOfBoundsShader = GlassShaders.gaussianBlurFragment.replace("uTaps[5]", "uTaps[6]")
        val oobReport = validateGlslEs100Program(
            GlassShaders.quadVertex,
            GlassShaders.gaussianProgram.copy(fragmentSource = outOfBoundsShader)
        )
        assertTrue(
            "Expected out-of-bounds index error, got: ${oobReport.errors}",
            oobReport.errors.any { it.contains("out of bounds") && it.contains("uTaps[6]") }
        )

        val missingTapShader = GlassShaders.gaussianBlurFragment.replace("uTaps[5]", "uTaps[4]")
        val missingReport = validateGlslEs100Program(
            GlassShaders.quadVertex,
            GlassShaders.gaussianProgram.copy(fragmentSource = missingTapShader)
        )
        assertEquals(emptyList<String>(), missingReport.errors)
        assertTrue("Expected tap 5 to be missing from sampled set", 5 !in missingReport.constantSubscripts["uTaps"].orEmpty())
    }

    @Test
    fun validatorRejectsUniformContractMismatchesAndGlslEs300Syntax() {
        val mismatchReport = validateGlslEs100Program(
            GlassShaders.quadVertex,
            GlassShaders.copyProgram.copy(uniforms = listOf("uMissingUniform"))
        )
        assertTrue(
            "Expected missing uniform error, got: ${mismatchReport.errors}",
            mismatchReport.errors.any { it.contains("uMissingUniform") }
        )

        val es3Fragment = """
            #version 300 es
            uniform sampler2D uTexture;
            varying vec2 vUv;
            void main() {
                gl_FragColor = vec4(texture(uTexture, vUv).rgb, 1.0);
            }
        """.trimIndent()
        val es3Report = validateGlslEs100Program(
            GlassShaders.quadVertex,
            GlassShaders.copyProgram.copy(fragmentSource = es3Fragment)
        )
        assertTrue("Expected #version 300 es rejection, got: ${es3Report.errors}", es3Report.errors.any { it.contains("300 es") })
        assertTrue("Expected missing precision rejection, got: ${es3Report.errors}", es3Report.errors.any { it.contains("precision") })
        assertTrue("Expected texture() rejection, got: ${es3Report.errors}", es3Report.errors.any { it.contains("texture2D") })
    }

    @Test
    fun validatorAcceptsRefactoredGaussianBlurWithRenamedLocals() {
        val taps = (0 until GlassShaders.tapPairs).joinToString("\n") { idx ->
            """
                vec2 t$idx = uTaps[$idx];
                vec2 d$idx = t$idx.x * uDirection / uTextureSize;
                acc += (texture2D(uTexture, vUv - d$idx).rgb + texture2D(uTexture, vUv + d$idx).rgb) * t$idx.y;
            """.trimIndent()
        }
        val refactored = """
            precision mediump float;
            uniform sampler2D uTexture;
            uniform vec2 uTextureSize;
            uniform vec2 uDirection;
            uniform float uCenterWeight;
            uniform vec2 uTaps[${GlassShaders.tapPairs}];
            varying vec2 vUv;

            void main() {
                vec3 acc = texture2D(uTexture, vUv).rgb * uCenterWeight;
                $taps
                gl_FragColor = vec4(acc, 1.0);
            }
        """.trimIndent()

        val report = validateGlslEs100Program(
            GlassShaders.quadVertex,
            GlassShaders.gaussianProgram.copy(fragmentSource = refactored)
        )
        assertEquals(emptyList<String>(), report.errors)
        assertEquals((0 until GlassShaders.tapPairs).toSet(), report.constantSubscripts["uTaps"])
    }
}

private data class GlslValidationReport(
    val errors: List<String>,
    val uniformArraySizes: Map<String, Int>,
    val constantSubscripts: Map<String, Set<Int>>
)

private data class GlslToken(val text: String, val isIdentifier: Boolean, val isNumber: Boolean)

private data class GlslParsedShader(
    val tokens: List<GlslToken>,
    val attributes: Set<String>,
    val varyings: Set<String>,
    val uniforms: Set<String>,
    val uniformArraySizes: Map<String, Int>,
    val constInts: Map<String, Int>,
    val hasFloatPrecision: Boolean,
    val declarationBracketIndices: Set<Int>
)

private fun validateGlslEs100Program(vertexSource: String, spec: ShaderProgramSpec): GlslValidationReport {
    val errors = mutableListOf<String>()
    val vertex = parseGlslEs100(vertexSource, "vertex(${spec.name})", isFragment = false, errors = errors)
    val fragment = parseGlslEs100(spec.fragmentSource, "fragment(${spec.name})", isFragment = true, errors = errors)

    if ("aPosition" !in vertex.attributes) {
        errors += "Vertex shader for '${spec.name}' must declare attribute 'aPosition'."
    }
    if (vertex.tokens.none { it.isIdentifier && it.text == "gl_Position" }) {
        errors += "Vertex shader for '${spec.name}' must assign gl_Position."
    }
    if (fragment.tokens.none { it.isIdentifier && it.text == "gl_FragColor" }) {
        errors += "Fragment shader '${spec.name}' must assign gl_FragColor."
    }
    if (!fragment.hasFloatPrecision) {
        errors += "Fragment shader '${spec.name}' must declare a GLSL ES 1.00 float precision qualifier (e.g. 'precision mediump float;')."
    }

    val missingVaryings = fragment.varyings - vertex.varyings
    if (missingVaryings.isNotEmpty()) {
        errors += "Fragment shader '${spec.name}' declares varyings not provided by quadVertex: $missingVaryings."
    }

    val expectedUniforms = (listOf("uTexture") + spec.uniforms).map { it.substringBefore("[") }.toSet()
    val missingUniforms = expectedUniforms - fragment.uniforms
    val extraUniforms = fragment.uniforms - expectedUniforms
    if (missingUniforms.isNotEmpty()) {
        errors += "Fragment shader '${spec.name}' is missing uniform declarations required by ShaderProgramSpec: $missingUniforms."
    }
    if (extraUniforms.isNotEmpty()) {
        errors += "Fragment shader '${spec.name}' declares uniforms not listed in ShaderProgramSpec: $extraUniforms."
    }

    val fragmentMainIndex = findMainBodyStart(fragment.tokens)
    if (fragmentMainIndex < 0) {
        errors += "Fragment shader '${spec.name}' must define void main()."
    }
    if (findMainBodyStart(vertex.tokens) < 0) {
        errors += "Vertex shader for '${spec.name}' must define void main()."
    }

    // Verify every required uniform is referenced in shader code (not just declared).
    val identifierCounts = fragment.tokens.filter { it.isIdentifier }.groupingBy { it.text }.eachCount()
    for (uniform in expectedUniforms intersect fragment.uniforms) {
        if ((identifierCounts[uniform] ?: 0) < 2) {
            errors += "Uniform '$uniform' in fragment shader '${spec.name}' is declared but never referenced."
        }
    }

    // Enforce GLSL ES 1.00 constant-integer indexing on every array subscript in fragment shaders.
    val constantSubscripts = mutableMapOf<String, MutableSet<Int>>()
    val tokens = fragment.tokens
    var i = 0
    while (i < tokens.size) {
        if (tokens[i].text == "[" && i !in fragment.declarationBracketIndices && i > 0 && tokens[i - 1].isIdentifier) {
            val arrayName = tokens[i - 1].text
            val close = findMatchingBracket(tokens, i, "[", "]")
            if (close < 0) {
                errors += "Fragment shader '${spec.name}' has an unclosed '[' after '$arrayName'."
                break
            }
            val exprTokens = tokens.subList(i + 1, close)
            val constantValue = evaluateConstIntExpression(exprTokens, fragment.constInts)
            if (constantValue == null) {
                val rawExpr = exprTokens.joinToString("") { it.text }
                errors += "Fragment shader '${spec.name}' indexes '$arrayName[$rawExpr]' with a non-constant expression. " +
                    "GLSL ES 1.00 fragment shaders on Android 5-7 GPUs do not guarantee non-constant array indexing; " +
                    "unroll the accesses with constant integer indices (0, 1, ...)."
            } else {
                constantSubscripts.getOrPut(arrayName) { mutableSetOf() }.add(constantValue)
                val declaredSize = fragment.uniformArraySizes[arrayName]
                if (declaredSize != null && (constantValue < 0 || constantValue >= declaredSize)) {
                    errors += "Fragment shader '${spec.name}' indexes '$arrayName[$constantValue]' out of bounds for array size $declaredSize."
                }
            }
            i = close + 1
            continue
        }
        i++
    }

    return GlslValidationReport(
        errors = errors,
        uniformArraySizes = fragment.uniformArraySizes,
        constantSubscripts = constantSubscripts
    )
}

private fun parseGlslEs100(
    source: String,
    label: String,
    isFragment: Boolean,
    errors: MutableList<String>
): GlslParsedShader {
    for (line in source.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.startsWith("#version") && trimmed.contains("300 es")) {
            errors += "$label uses '#version 300 es', which is unsupported on OpenGL ES 2.0 (GLSL ES 1.00)."
        }
    }

    val tokens = tokenizeGlsl(source)
    checkGlslDelimiters(tokens, label)?.let { errors += it }

    for (i in 0 until tokens.size - 1) {
        if (tokens[i].isIdentifier && tokens[i].text == "texture" && tokens[i + 1].text == "(") {
            errors += "$label calls GLSL ES 3.00 'texture(...)'. Use GLSL ES 1.00 'texture2D(...)' instead."
        }
    }

    val attributes = mutableSetOf<String>()
    val varyings = mutableSetOf<String>()
    val uniforms = mutableSetOf<String>()
    val uniformArraySizes = mutableMapOf<String, Int>()
    val constInts = mutableMapOf<String, Int>()
    val declarationBracketIndices = mutableSetOf<Int>()
    var hasFloatPrecision = false

    val precisionQualifiers = setOf("lowp", "mediump", "highp")
    var braceDepth = 0
    var i = 0
    while (i < tokens.size) {
        when (tokens[i].text) {
            "{" -> {
                braceDepth++
                i++
            }
            "}" -> {
                braceDepth = (braceDepth - 1).coerceAtLeast(0)
                i++
            }
            "precision" -> {
                if (braceDepth == 0 && i + 3 < tokens.size &&
                    tokens[i + 1].text in precisionQualifiers &&
                    tokens[i + 2].text == "float" &&
                    tokens[i + 3].text == ";"
                ) {
                    hasFloatPrecision = true
                    i += 4
                } else {
                    i++
                }
            }
            "attribute", "varying", "uniform" -> {
                if (braceDepth == 0) {
                    val qualifier = tokens[i].text
                    var cursor = i + 1
                    if (cursor < tokens.size && tokens[cursor].text in precisionQualifiers) cursor++
                    // Skip type token.
                    if (cursor < tokens.size) cursor++
                    if (cursor < tokens.size && tokens[cursor].isIdentifier) {
                        val name = tokens[cursor].text
                        when (qualifier) {
                            "attribute" -> attributes += name
                            "varying" -> varyings += name
                            "uniform" -> uniforms += name
                        }
                        cursor++
                        if (cursor < tokens.size && tokens[cursor].text == "[") {
                            declarationBracketIndices += cursor
                            val close = findMatchingBracket(tokens, cursor, "[", "]")
                            if (close > cursor) {
                                val size = evaluateConstIntExpression(tokens.subList(cursor + 1, close), constInts)
                                if (qualifier == "uniform" && size != null) {
                                    uniformArraySizes[name] = size
                                }
                                cursor = close + 1
                            }
                        }
                    }
                    while (cursor < tokens.size && tokens[cursor].text != ";") cursor++
                    i = (cursor + 1).coerceAtMost(tokens.size)
                } else {
                    i++
                }
            }
            "const" -> {
                if (i + 4 < tokens.size && tokens[i + 1].text == "int" &&
                    tokens[i + 2].isIdentifier && tokens[i + 3].text == "="
                ) {
                    val name = tokens[i + 2].text
                    var semi = i + 4
                    while (semi < tokens.size && tokens[semi].text != ";") semi++
                    val value = evaluateConstIntExpression(tokens.subList(i + 4, semi), constInts)
                    if (value != null) constInts[name] = value
                    i = (semi + 1).coerceAtMost(tokens.size)
                } else {
                    i++
                }
            }
            else -> {
                // Also mark non-uniform array declarations like `float arr[4];` so they aren't flagged as subscripts.
                if (isFragment && i + 2 < tokens.size &&
                    tokens[i].isIdentifier &&
                    tokens[i + 1].isIdentifier &&
                    tokens[i + 2].text == "[" &&
                    tokens[i].text in setOf("float", "int", "bool", "vec2", "vec3", "vec4", "ivec2", "ivec3", "ivec4", "mat2", "mat3", "mat4")
                ) {
                    declarationBracketIndices += i + 2
                }
                i++
            }
        }
    }

    return GlslParsedShader(
        tokens = tokens,
        attributes = attributes,
        varyings = varyings,
        uniforms = uniforms,
        uniformArraySizes = uniformArraySizes,
        constInts = constInts,
        hasFloatPrecision = hasFloatPrecision,
        declarationBracketIndices = declarationBracketIndices
    )
}

private fun findMainBodyStart(tokens: List<GlslToken>): Int {
    for (i in 0 until tokens.size - 4) {
        if (tokens[i].text == "void" &&
            tokens[i + 1].text == "main" &&
            tokens[i + 2].text == "(" &&
            tokens[i + 3].text == ")" &&
            tokens[i + 4].text == "{"
        ) {
            return i + 4
        }
    }
    return -1
}

private fun findMatchingBracket(tokens: List<GlslToken>, openIndex: Int, open: String, close: String): Int {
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
    return -1
}

private class ConstIntParser(
    private val tokens: List<GlslToken>,
    private val constInts: Map<String, Int>
) {
    private var pos = 0

    fun parseAll(): Int? {
        if (tokens.isEmpty()) return null
        val result = parseExpr() ?: return null
        return if (pos == tokens.size) result else null
    }

    private fun parseExpr(): Int? {
        var left = parseTerm() ?: return null
        while (pos < tokens.size && (tokens[pos].text == "+" || tokens[pos].text == "-")) {
            val op = tokens[pos++].text
            val right = parseTerm() ?: return null
            left = if (op == "+") left + right else left - right
        }
        return left
    }

    private fun parseTerm(): Int? {
        var left = parseFactor() ?: return null
        while (pos < tokens.size && (tokens[pos].text == "*" || tokens[pos].text == "/")) {
            val op = tokens[pos++].text
            val right = parseFactor() ?: return null
            if (op == "/" && right == 0) return null
            left = if (op == "*") left * right else left / right
        }
        return left
    }

    private fun parseFactor(): Int? {
        if (pos >= tokens.size) return null
        val token = tokens[pos]
        return when {
            token.text == "+" -> {
                pos++
                parseFactor()
            }
            token.text == "-" -> {
                pos++
                parseFactor()?.let { -it }
            }
            token.text == "(" -> {
                pos++
                val value = parseExpr() ?: return null
                if (pos >= tokens.size || tokens[pos].text != ")") return null
                pos++
                value
            }
            token.isNumber -> {
                pos++
                token.text.toIntOrNull()
            }
            token.isIdentifier -> {
                pos++
                constInts[token.text]
            }
            else -> null
        }
    }
}

private fun evaluateConstIntExpression(tokens: List<GlslToken>, constInts: Map<String, Int>): Int? =
    ConstIntParser(tokens, constInts).parseAll()

private fun checkGlslDelimiters(tokens: List<GlslToken>, label: String): String? {
    val stack = ArrayDeque<String>()
    val pairs = mapOf(")" to "(", "}" to "{", "]" to "[")
    for (token in tokens) {
        when (token.text) {
            "(", "{", "[" -> stack.addLast(token.text)
            ")", "}", "]" -> {
                if (stack.isEmpty() || stack.removeLast() != pairs[token.text]) {
                    return "$label has unbalanced delimiter '${token.text}'."
                }
            }
        }
    }
    return if (stack.isEmpty()) null else "$label has unclosed delimiter '${stack.last()}'."
}

private fun tokenizeGlsl(source: String): List<GlslToken> {
    val tokens = mutableListOf<GlslToken>()
    var i = 0
    while (i < source.length) {
        val ch = source[i]
        when {
            ch.isWhitespace() -> i++
            ch == '#' -> {
                while (i < source.length && source[i] != '\n') i++
            }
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
                tokens += GlslToken(source.substring(start, i), isIdentifier = true, isNumber = false)
            }
            ch.isDigit() || (ch == '.' && i + 1 < source.length && source[i + 1].isDigit()) -> {
                val start = i
                while (i < source.length && (source[i].isDigit() || source[i] == '.')) i++
                tokens += GlslToken(source.substring(start, i), isIdentifier = false, isNumber = true)
            }
            i + 1 < source.length && source.substring(i, i + 2) in setOf("<=", ">=", "==", "!=", "&&", "||", "+=", "-=", "*=", "/=", "++", "--") -> {
                tokens += GlslToken(source.substring(i, i + 2), isIdentifier = false, isNumber = false)
                i += 2
            }
            else -> {
                tokens += GlslToken(ch.toString(), isIdentifier = false, isNumber = false)
                i++
            }
        }
    }
    return tokens
}
