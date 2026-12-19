// Prints "said -> plan" for each input line, with Vajra's own rules (Router.plan), so e2e/check_rules.py and
// e2e/score_phrasings.py can score thousands of sentences in seconds without a phone. Input: "said" or "context<TAB>said"
// (context = "home" or the app on screen). Build: see e2e/tools/README.md.
import com.vajra.agent.*

fun main() {
    generateSequence(::readLine).forEach { line ->
        if (line.isBlank()) return@forEach
        val (ctx, said) = if ('\t' in line) line.substringBefore('\t') to line.substringAfter('\t') else "home" to line
        val c = if (ctx == "home") Ctx() else Ctx(onHome = false, app = ctx)
        println("$line -> " + Router.plan(said, c).joinToString(" | "))
    }
}
