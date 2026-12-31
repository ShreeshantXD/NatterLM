package dev.natter.mobile.ondevice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class HuggingFaceTest {
    private val commit = "0123456789abcdef0123456789abcdef01234567"
    private val sha = "a".repeat(64)

    private fun sibling(name: String, size: Long, lfs: Boolean = true) =
        """{"rfilename":"$name","size":$size${if (lfs) ""","lfs":{"sha256":"$sha","size":$size}""" else ""}}"""

    private fun repo(tags: String = """"gguf","license:mit"""", gated: String = "false", id: String = "maker/Model-GGUF", vararg files: String) =
        """{"id":"$id","sha":"$commit","gated":$gated,"tags":[$tags],"gguf":{"architecture":"qwen3"},"siblings":[${files.joinToString(",")}]}"""

    @Test
    fun onlyHuggingFaceLinksAndIdsAreAccepted() {
        listOf(
            "owner/name", " owner/name ", "https://huggingface.co/owner/name", "https://huggingface.co/owner/name/",
            "https://huggingface.co/owner/name/tree/main", "https://huggingface.co/owner/name/blob/main/a.gguf?download=true",
        ).forEach { assertEquals(it, "owner/name", parseRepoLink(it)) }
        listOf(
            "", "name", "a/b/c", "../name", "owner/..", "huggingface.co/owner/name", "http://huggingface.co/owner/name", "https://huggingface.co.evil.com/owner/name",
            "https://huggingface.co:8443/owner/name", "https://me@huggingface.co/owner/name", "https://huggingface.co/owner", "https://huggingface.co/datasets/owner",
            "own er/name", "ftp://huggingface.co/owner/name",
        ).forEach { assertNull(it, parseRepoLink(it)) }
    }

    @Test
    fun repositoryFilesAreFilteredAndOrdered() {
        val model = parseRepo(
            repo(
                files = arrayOf(
                    sibling("m-Q8_0.gguf", 800), sibling("m-Q4_K_M.gguf", 400), sibling("m-IQ2_M.gguf", 200), sibling("sub/m-Q5_K_M.gguf", 500),
                    sibling("mmproj-F16.gguf", 10), sibling("m-00001-of-00003.gguf", 10), sibling("imatrix.gguf", 10), sibling("m.imatrix.gguf", 10),
                    sibling("nohash.gguf", 10, lfs = false), sibling("m.task", 10), sibling("m_Google_Tensor_G5.litertlm", 10), sibling("m-web.litertlm", 10),
                    sibling("../up.gguf", 10), sibling("README.md", 10),
                ),
            ),
        )
        assertEquals(listOf("m-Q4_K_M.gguf", "m-IQ2_M.gguf", "sub/m-Q5_K_M.gguf", "m-Q8_0.gguf"), model.files.map { it.path })
        assertEquals("mit", model.licence)
        assertEquals("qwen3", model.architecture)
        assertNull(hubProblem(model, "m-Q4_K_M.gguf", true))
        assertTrue("ACCOUNT" in hubProblem(model.copy(gated = true), "m.gguf", true)!!)
        assertTrue("FILE-TYPE" in hubProblem(model, "m.gguf", false)!!)
        assertTrue("MODEL-TYPE" in hubProblem(model.copy(architecture = "new-thing"), "m.gguf", true)!!)
        assertTrue(parseRepo(repo(gated = "\"auto\"", files = arrayOf())).gated)
    }

    @Test
    fun adultModelsAreHidden() {
        val search = """[
            {"id":"a/good","downloads":5,"gated":false,"tags":["gguf"],"cardData":{"license":"apache-2.0"}},
            {"id":"a/x-NSFW-GGUF","downloads":4,"tags":[]},
            {"id":"a/other","downloads":3,"tags":["not-for-all-audiences"]},
            {"id":"a/third","downloads":2,"tags":["nsfw"]},
            {"id":"a/locked","downloads":1,"gated":"manual","tags":["license:llama3"]}]"""
        assertEquals(listOf(HubRepo("a/good", 5, "apache-2.0", false), HubRepo("a/locked", 1, "llama3", true)), parseSearch(search))
        val refused = assertThrows(IOException::class.java) { parseRepo(repo(tags = "\"not-for-all-audiences\"", files = arrayOf())) }
        assertTrue("ADULT" in hubError(refused))
        assertThrows(IOException::class.java) { parseRepo(repo(id = "a/nsfw-model", files = arrayOf())) }
    }

    @Test
    fun quantisationComesFromTheName() {
        assertEquals("Q4_K_M", quantisation("Qwen3-0.6B-Q4_K_M.gguf"))
        assertEquals("Q4_K_M", quantisation("qwen2.5-1.5b-instruct-q4_k_m.gguf"))
        assertEquals("Q8", quantisation("model_q8_ekv4096.litertlm"))
        assertNull(quantisation("gemma-4-E2B-it.litertlm"))
    }

    @Test
    fun namesFromStrangersAreMadeSafeAndUnique() {
        assertEquals("a-b-c.gguf", cleanName("dir/a b;c.gguf"))
        assertEquals("evil.gguf", cleanName("..\\..\\..evil.gguf"))
        assertEquals("a.gguf", cleanName("a....gguf"))
        assertTrue(cleanName("x".repeat(400) + ".gguf").let { it.length <= 150 && it.endsWith(".gguf") })
        assertEquals("m.gguf", uniqueName("m.gguf", "me") { false })
        assertEquals("me-m.gguf", uniqueName("m.gguf", "me") { it == "m.gguf" })
        assertEquals("me-2-m.gguf", uniqueName("m.gguf", "me") { it == "m.gguf" || it == "me-m.gguf" })
    }

    @Test
    fun anotherFileWithTheSameNameDoesNotReplaceAModel() {
        val model = parseRepo(repo(files = arrayOf(sibling("m.gguf", 10), sibling("sub/m.gguf", 20))))
        val other = PhoneModel("m", "", true, 0, "mit", "a/b", commit, "m.gguf", 10, "b".repeat(64))
        assertEquals(listOf("maker-m.gguf", "maker-2-m.gguf"), hubModels(mapOf("m.gguf" to other), listOf("m.gguf"), emptySet(), model).map { it.file })
        val same = other.copy(sha256 = sha, file = "kept.gguf")
        assertEquals("kept.gguf", hubModels(mapOf("kept.gguf" to same), listOf("kept.gguf"), emptySet(), model).first().file)
    }

    @Test
    fun savedDetailsSurviveAndBrokenOnesAreIgnored() {
        val model = PhoneModel("m", "", true, 0, "mit", "a/b", commit, "m.gguf", 10, sha, "sub folder/m#1.gguf")
        assertEquals(model, parseRecord(recordJson(model)))
        assertEquals("https://huggingface.co/a/b/resolve/$commit/sub%20folder/m%231.gguf", model.url)
        assertNull(parseRecord("{\"name\":"))
        assertNull(parseRecord("{}"))
        assertNull(parseRecord(recordJson(model.copy(file = "../m.gguf"))))
    }

    @Test
    fun fitDependsOnSizeAndMemory() {
        val gib = 1L shl 30
        assertEquals(Fit.WELL, fitFor(2 * gib, 8 * gib))
        assertEquals(Fit.SLOW, fitFor(4 * gib, 8 * gib))
        assertEquals(Fit.TOO_BIG, fitFor(5 * gib, 8 * gib))
        assertEquals(Fit.TOO_BIG, fitFor(3 * gib / 2, 5 * gib / 2))
    }

    @Test
    fun downloadedFilesMustBeModels() {
        val file = File.createTempFile("model", ".part")
        try {
            file.writeText("LITERTLM rest")
            assertNull(modelProblem(file, "a.litertlm"))
            assertNotNull(modelProblem(file, "a.gguf"))
            file.writeText("<html>")
            assertNotNull(modelProblem(file, "a.litertlm"))
        } finally {
            file.delete()
        }
    }
}
