package com.vajra.agent

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Simple line drawings Vajra can sketch with a finger (pencil tool), like a person doodling:
 * "draw a sheep", "draw a house". Each drawing is a list of strokes; each stroke is points
 * in a 0-100 box (x right, y down). Pure Kotlin so it can be tested on a computer.
 */
object Sketches {

    typealias Stroke = List<Pair<Float, Float>>

    private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float, n: Int = 28, from: Double = 0.0, to: Double = 2 * PI): Stroke =
        (0..n).map { i -> val a = from + (to - from) * i / n; (cx + rx * cos(a)).toFloat() to (cy + ry * sin(a)).toFloat() }

    private fun circle(cx: Float, cy: Float, r: Float, n: Int = 24) = ellipse(cx, cy, r, r, n)
    private fun line(vararg p: Float): Stroke = p.toList().chunked(2).map { it[0] to it[1] }

    /** A fluffy outline: an ellipse whose edge bulges in small bumps (wool, clouds, tree tops). */
    private fun fluffy(cx: Float, cy: Float, rx: Float, ry: Float, bumps: Int = 11): Stroke =
        (0..bumps * 6).map { i ->
            val a = 2 * PI * i / (bumps * 6)
            val k = 1 + 0.13 * kotlin.math.abs(sin(a * bumps / 2))
            (cx + rx * k * cos(a)).toFloat() to (cy + ry * k * sin(a)).toFloat()
        }

    private fun star(cx: Float, cy: Float, r: Float): Stroke =
        (0..10).map { i -> val a = -PI / 2 + PI * i / 5; val rr = if (i % 2 == 0) r else r * 0.42f
            (cx + rr * cos(a)).toFloat() to (cy + rr * sin(a)).toFloat() }

    private val LIBRARY: Map<String, () -> List<Stroke>> = mapOf(
        "sheep" to { listOf(
            fluffy(52f, 52f, 26f, 17f),                       // woolly body
            ellipse(22f, 42f, 8f, 10f),                        // head
            line(17f, 34f, 12f, 31f, 15f, 37f),                // ear
            circle(20f, 40f, 1.2f, 8),                         // eye
            line(38f, 67f, 38f, 82f), line(46f, 68f, 46f, 83f),
            line(60f, 68f, 60f, 83f), line(68f, 67f, 68f, 82f),// legs
            line(78f, 48f, 84f, 46f),                          // tail
        ) },
        "cat" to { listOf(
            ellipse(50f, 64f, 22f, 18f), circle(50f, 34f, 14f),
            line(39f, 25f, 37f, 12f, 46f, 21f), line(54f, 21f, 63f, 12f, 61f, 25f),
            circle(45f, 32f, 1.5f, 8), circle(55f, 32f, 1.5f, 8), line(48f, 38f, 50f, 40f, 52f, 38f),
            line(42f, 39f, 30f, 37f), line(58f, 39f, 70f, 37f),
            ellipse(80f, 60f, 6f, 18f, 16, -PI / 2, PI / 2),
        ) },
        "house" to { listOf(
            line(20f, 45f, 80f, 45f, 80f, 88f, 20f, 88f, 20f, 45f),
            line(14f, 47f, 50f, 15f, 86f, 47f),
            line(42f, 88f, 42f, 66f, 58f, 66f, 58f, 88f),
            line(26f, 54f, 36f, 54f, 36f, 63f, 26f, 63f, 26f, 54f),
            line(64f, 54f, 74f, 54f, 74f, 63f, 64f, 63f, 64f, 54f),
        ) },
        "tree" to { listOf(fluffy(50f, 34f, 26f, 22f, 9), line(45f, 55f, 45f, 90f), line(55f, 55f, 55f, 90f), line(30f, 90f, 70f, 90f)) },
        "sun" to { listOf(circle(50f, 50f, 16f)) + (0 until 12).map { i -> val a = 2 * PI * i / 12
            line((50 + 22 * cos(a)).toFloat(), (50 + 22 * sin(a)).toFloat(), (50 + 32 * cos(a)).toFloat(), (50 + 32 * sin(a)).toFloat()) } },
        "flower" to { (0 until 6).map { i -> val a = 2 * PI * i / 6
            ellipse((50 + 13 * cos(a)).toFloat(), (35 + 13 * sin(a)).toFloat(), 8f, 8f, 16) } +
            listOf(circle(50f, 35f, 7f), line(50f, 50f, 50f, 92f), ellipse(60f, 72f, 9f, 4f, 16)) },
        "star" to { listOf(star(50f, 52f, 36f)) },
        "heart" to { listOf((0..40).map { i -> val t = 2 * PI * i / 40
            (50 + 2.1f * 16 * sin(t).let { it * it * it }).toFloat() to
                (45 - 2.1f * (13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t))).toFloat() }) },
        "smiley" to { listOf(circle(50f, 50f, 34f), circle(38f, 40f, 3f, 10), circle(62f, 40f, 3f, 10),
            ellipse(50f, 56f, 18f, 13f, 20, 0.15 * PI, 0.85 * PI)) },
        "fish" to { listOf(ellipse(45f, 50f, 28f, 16f), line(72f, 50f, 88f, 36f, 88f, 64f, 72f, 50f), circle(30f, 46f, 2f, 8),
            ellipse(52f, 50f, 6f, 12f, 12, -PI / 2, PI / 2)) },
        "person" to { listOf(circle(50f, 20f, 10f), line(50f, 30f, 50f, 62f), line(30f, 42f, 50f, 38f, 70f, 42f),
            line(50f, 62f, 36f, 90f), line(50f, 62f, 64f, 90f)) },
        "car" to { listOf(line(12f, 62f, 12f, 48f, 30f, 46f, 40f, 32f, 66f, 32f, 76f, 46f, 88f, 50f, 88f, 62f, 12f, 62f),
            circle(30f, 64f, 8f), circle(70f, 64f, 8f), line(42f, 36f, 42f, 46f), line(44f, 46f, 74f, 46f)) },
        "cloud" to { listOf(fluffy(50f, 50f, 32f, 16f, 7)) },
        "moon" to { listOf(ellipse(50f, 50f, 30f, 30f, 28, 0.35 * PI, 1.65 * PI) + ellipse(62f, 50f, 22f, 25f, 20, 1.5 * PI, 0.5 * PI).reversed()) },
        "boat" to { listOf(line(15f, 60f, 85f, 60f, 72f, 78f, 28f, 78f, 15f, 60f), line(50f, 60f, 50f, 15f), line(50f, 18f, 75f, 52f, 50f, 52f)) },
        "bird" to { listOf(ellipse(28f, 50f, 14f, 10f, 16, PI, 2 * PI), ellipse(56f, 50f, 14f, 10f, 16, PI, 2 * PI)) },
        "apple" to { listOf(fluffy(50f, 58f, 26f, 26f, 2), line(50f, 34f, 52f, 20f), ellipse(60f, 24f, 8f, 4f, 12)) },
        "mountain" to { listOf(line(8f, 85f, 38f, 30f, 55f, 58f, 70f, 40f, 92f, 85f, 8f, 85f), line(30f, 45f, 38f, 30f, 46f, 45f)) },
        "dog" to { listOf(ellipse(55f, 60f, 24f, 14f), circle(28f, 42f, 11f), ellipse(20f, 40f, 5f, 11f, 16),
            circle(26f, 40f, 1.5f, 8), line(40f, 72f, 40f, 88f), line(48f, 73f, 48f, 89f), line(64f, 73f, 64f, 89f),
            line(72f, 72f, 72f, 88f), line(79f, 56f, 88f, 44f)) },
    )

    private val ALIASES = mapOf(
        "lamb" to "sheep", "kitten" to "cat", "kitty" to "cat", "home" to "house", "hut" to "house", "sunflower" to "flower",
        "rose" to "flower", "smile" to "smiley", "smiley face" to "smiley", "happy face" to "smiley", "face" to "smiley",
        "man" to "person", "woman" to "person", "boy" to "person", "girl" to "person", "stick figure" to "person", "human" to "person",
        "puppy" to "dog", "ship" to "boat", "mountains" to "mountain", "hill" to "mountain", "love" to "heart",
    )

    val names: Set<String> get() = LIBRARY.keys

    /** The drawing for a spoken thing ("a cute sheep" -> sheep), or null if not in the library. */
    fun find(what: String): List<Stroke>? {
        val w = what.lowercase().replace(Regex("^(?:a|an|the|some|one|cute|little|big|small|simple|nice)\\s+"), "")
            .replace(Regex("^(?:cute|little|big|small|simple|nice)\\s+"), "").trim().removeSuffix("s")
        val key = ALIASES[w] ?: ALIASES["${w}s"] ?: w.takeIf { it in LIBRARY } ?: LIBRARY.keys.firstOrNull { w.endsWith(it) }
            ?: ALIASES.keys.firstOrNull { w.endsWith(it) }?.let { ALIASES[it] }
        return key?.let { LIBRARY[it]?.invoke() }
    }

    /** Strokes from the on-device AI, one per line: "x,y x,y x,y" in 0-100. */
    fun parse(text: String): List<Stroke> = text.lines().mapNotNull { l ->
        val pts = Regex("(-?\\d+(?:\\.\\d+)?)\\s*,\\s*(-?\\d+(?:\\.\\d+)?)").findAll(l)
            .map { it.groupValues[1].toFloat().coerceIn(0f, 100f) to it.groupValues[2].toFloat().coerceIn(0f, 100f) }.toList()
        pts.takeIf { it.size >= 2 }
    }.take(24)
}
