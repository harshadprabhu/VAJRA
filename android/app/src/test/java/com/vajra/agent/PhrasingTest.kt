package com.vajra.agent

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Scores the instant rules on e2e/phrasings.tsv: 4,500 everyday ways of saying things, written apart from the rules
 * (e2e/gen_phrasings.py). Fails the build if the share understood as intended drops below the floor, so a change that
 * makes Vajra misunderstand people can't ship. Raise FLOOR as the score improves.
 */
class PhrasingTest {
    private val FLOOR = 0.95

    @Test
    fun understandsEverydayPhrasings() {
        val f = listOf("../../e2e/phrasings.tsv", "../e2e/phrasings.tsv", "e2e/phrasings.tsv").map { File(it) }.firstOrNull { it.exists() }
            ?: return // not in a checkout (nothing to score)
        var ok = 0; var all = 0
        val fails = ArrayList<String>()
        f.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
            val (_, ctx, said, exp) = line.split("\t")
            val c = if (ctx == "home") Ctx() else Ctx(onHome = false, app = ctx)
            val plan = Router.plan(said, c).joinToString(" | ")
            var pos = 0; var good = true
            for (e in exp.split(" ;; ").filter { it.isNotEmpty() }) {
                if (e.startsWith("!")) { if (Regex(e.drop(1), RegexOption.IGNORE_CASE).containsMatchIn(plan)) good = false; continue }
                val m = Regex(e, RegexOption.IGNORE_CASE).find(plan, pos)
                if (m == null) { good = false; break }
                pos = m.range.last + 1
            }
            all++; if (good) ok++ else if (fails.size < 25) fails.add("$said\n    want $exp\n    got  $plan")
        }
        val share = ok.toDouble() / all
        println("Everyday phrasings understood: $ok of $all (${"%.1f".format(share * 100)}%)")
        assertTrue("Only $ok of $all everyday phrasings understood (floor ${FLOOR * 100}%). First misses:\n" + fails.joinToString("\n"), share >= FLOOR)
    }
}
