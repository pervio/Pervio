package app.pervio.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The same ids, to the same makers, as the iOS app's CursorModelVendorTests. */
class ModelVendorTest {
    @Test fun realIdsMapToTheirMakers() {
        val cases = listOf(
            // Cursor's own list (`agent models`, 2026-10-18)
            "claude-opus-5-thinking-high" to "anthropic", "claude-fable-5-thinking-high" to "anthropic", "claude-sonnet-5-thinking-high" to "anthropic",
            "gpt-5.3-codex" to "openai", "gpt-5.2" to "openai", "gpt-5.6-sol-high" to "openai", "o3-pro" to "openai",
            "gemini-3.7-flash-high" to "gemini", "grok-4.7-high" to "grok", "cursor-grok-4.5-high" to "grok",
            "deepseek-v4" to "deepseek", "kimi-k2.5" to "kimi",
            // Antigravity's (`agy models`, 2026-12-07): Google's own and the Claude models it also runs
            "gemini-4-neon-high" to "gemini", "gemini-4-carbon-low" to "gemini", "gemini-pro-orchestrator" to "gemini",
            "claude-opus-5-5-high" to "anthropic", "claude-sonnet-5-5-medium" to "anthropic",
            "auto" to null, "composer-2.5" to null, "" to null, "something-else" to null,
        )
        for ((id, preset) in cases) assertEquals(id, preset, ModelVendor.of(id)?.preset)
    }

    @Test fun caseAndSpacesDoNotMatter() {
        assertEquals("openai", ModelVendor.of("  GPT-5.2 ")?.preset)
        assertEquals("Anthropic", ModelVendor.of("Claude-Opus-5")?.label)
    }

    @Test fun anOpusIdIsNotTakenForOpenAIsOSeries() {
        assertEquals("anthropic", ModelVendor.of("opus-5")?.preset)
        assertEquals("openai", ModelVendor.of("o4-mini")?.preset)
        assertNull(ModelVendor.of("orchestrator"))
    }
}
