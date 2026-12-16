package com.vajra.agent

import org.junit.Assert.assertTrue
import org.junit.Test

/** Fails the build if Vajra misunderstands any sentence in NluCorpus. */
class NluTest {
    @Test
    fun understandsEverydaySpeech() {
        val failures = NluCorpus.failures()
        assertTrue(
            "Vajra misunderstood ${failures.size} of ${NluCorpus.cases.size} commands:\n\n" + failures.joinToString("\n\n"),
            failures.isEmpty()
        )
    }
}
