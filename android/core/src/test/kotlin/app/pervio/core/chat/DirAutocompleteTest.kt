package app.pervio.core.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** The iOS app's DirAutocompleteTests, assertion for assertion: the two apps complete a typed path the same way. */
class DirAutocompleteTest {
    private fun entries(vararg e: Pair<String, Boolean>) = e.map { ServerFs.Entry(it.first, isDir = it.second) }

    @Test fun whatIsTypedSplitsIntoTheFolderToListAndTheBeginningOfAName() {
        assertEquals("~", DirAutocomplete.split("").parent)
        assertEquals("~", DirAutocomplete.split("~/Doc").parent)
        assertEquals("Doc", DirAutocomplete.split("~/Doc").prefix)
        assertEquals("~/Documents", DirAutocomplete.split("~/Documents/").parent)
        assertEquals("", DirAutocomplete.split("~/Documents/").prefix)
        assertEquals("/srv", DirAutocomplete.split("/srv/pro").parent)
        assertEquals("/", DirAutocomplete.split("/s").parent)
        assertEquals("a bare word completes under the home", "Doc", DirAutocomplete.split("Doc").prefix)
        assertEquals(DirAutocomplete.Split("~", ""), DirAutocomplete.split("~"))
        assertEquals(DirAutocomplete.Split("/", ""), DirAutocomplete.split("/"))
    }

    @Test fun completionsAreFoldersOnlyByTheBeginningOfTheirNameInTheSpellingTyped() {
        val e = entries("Documents" to true, "Downloads" to true, "docs" to true, "notes.txt" to false, ".hidden" to true)
        assertEquals(listOf("~/Documents/", "~/docs/"), DirAutocomplete.completions("~/Doc", e))
        assertEquals("a trailing slash lists every sub-folder; hidden ones and files never complete",
            listOf("~/Documents/", "~/Downloads/", "~/docs/"), DirAutocomplete.completions("~/", e))
        assertEquals(listOf("/srv/"), DirAutocomplete.completions("/s", entries("srv" to true)))
        assertEquals(listOf("~/Documents/Pervio/"), DirAutocomplete.completions("~/Documents/", entries("Pervio" to true)))
        assertEquals("no more than fit in a row of chips", 8, DirAutocomplete.completions("~/", (1..20).map { ServerFs.Entry("d$it", isDir = true) }).size)
    }
}
