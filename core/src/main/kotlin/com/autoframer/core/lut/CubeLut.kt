package com.autoframer.core.lut

/**
 * A parsed 3D LUT. Grid layout: red varies fastest, then green, then blue —
 * matching the standard `.cube` file row order. Index of color (r, g, b) grid
 * cell: ((b * size + g) * size + r) * 3.
 */
class Lut3D(
    val size: Int,
    val grid: FloatArray,
    val domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
    val domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
) {
    init {
        require(size in 2..256) { "LUT_3D_SIZE must be in 2..256, got $size" }
        require(grid.size == size * size * size * 3) {
            "grid must hold ${size * size * size * 3} floats, got ${grid.size}"
        }
        require(domainMin.size == 3 && domainMax.size == 3) { "domain arrays must hold 3 values" }
    }

    fun cellIndex(r: Int, g: Int, b: Int): Int = ((b * size + g) * size + r) * 3

    fun value(r: Int, g: Int, b: Int, channel: Int): Float = grid[cellIndex(r, g, b) + channel]
}

/**
 * Strict `.cube` parser. Supports TITLE, LUT_3D_SIZE, DOMAIN_MIN/MAX, comments
 * and blank lines. 1D LUTs are rejected with a clear message (documented
 * limitation — the grading engine ships deterministic procedural LUTs).
 */
object CubeLutParser {

    class ParseException(message: String) : IllegalArgumentException(message)

    fun parse(text: String): Lut3D {
        var size = -1
        var title: String? = null
        var domainMin = floatArrayOf(0f, 0f, 0f)
        var domainMax = floatArrayOf(1f, 1f, 1f)
        val data = ArrayList<Float>(4096)

        text.lines().forEachIndexed { idx, rawLine ->
            val line = rawLine.trim()
            val lineNo = idx + 1
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val upper = line.uppercase()
            when {
                upper.startsWith("TITLE") -> title = line.drop(5).trim().trim('"')
                upper.startsWith("LUT_1D_SIZE") ->
                    throw ParseException("line $lineNo: 1D LUTs are not supported (documented limitation)")
                upper.startsWith("LUT_3D_SIZE") -> {
                    val v = line.substringAfter("LUT_3D_SIZE", "").trim().toIntOrNull()
                        ?: throw ParseException("line $lineNo: bad LUT_3D_SIZE value")
                    if (v !in 2..256) throw ParseException("line $lineNo: LUT_3D_SIZE out of range: $v")
                    size = v
                }
                upper.startsWith("DOMAIN_MIN") -> domainMin = parseDomain(line, lineNo)
                upper.startsWith("DOMAIN_MAX") -> domainMax = parseDomain(line, lineNo)
                else -> {
                    if (size < 0) throw ParseException("line $lineNo: data row before LUT_3D_SIZE")
                    val parts = line.split(WHITESPACE).filter { it.isNotEmpty() }
                    if (parts.size != 3) throw ParseException("line $lineNo: expected 3 floats, got ${parts.size}")
                    for (p in parts) {
                        val f = p.toFloatOrNull()
                            ?: throw ParseException("line $lineNo: not a float: \"$p\"")
                        if (!f.isFinite()) throw ParseException("line $lineNo: non-finite value")
                        data.add(f)
                    }
                }
            }
        }

        if (size < 0) throw ParseException("missing LUT_3D_SIZE")
        val expected = size * size * size * 3
        if (data.size != expected) {
            throw ParseException("expected $expected data floats for size $size, got ${data.size}")
        }
        return Lut3D(size, data.toFloatArray(), domainMin, domainMax)
    }

    private fun parseDomain(line: String, lineNo: Int): FloatArray {
        val parts = line.split(WHITESPACE).drop(1).filter { it.isNotEmpty() }
        if (parts.size != 3) throw ParseException("line $lineNo: DOMAIN needs 3 values")
        val out = FloatArray(3)
        for (i in 0..2) {
            out[i] = parts[i].toFloatOrNull()
                ?: throw ParseException("line $lineNo: bad DOMAIN value \"${parts[i]}\"")
        }
        return out
    }

    private val WHITESPACE = Regex("\\s+")
}
