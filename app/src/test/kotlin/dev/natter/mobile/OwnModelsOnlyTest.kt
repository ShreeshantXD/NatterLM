package dev.natter.mobile

import dev.natter.mobile.opencode.OpencodeConfig
import dev.natter.mobile.opencode.OpencodeModel
import dev.natter.mobile.opencode.OpencodeSession
import dev.natter.mobile.opencode.isNatterUsable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OwnModelsOnlyTest {

    @Test
    fun openCodesFreeModelsAreRefusedOnItsOwnServiceOnly() {
        listOf("https://opencode.ai/zen/v1", "https://OpenCode.ai/v1", "https://api.opencode.ai/v1").forEach {
            assertTrue(it, isOpenCodeFreeModel(it, "big-pickle") && isOpenCodeFreeModel(it, "opencode/muse-ember-1.1-free"))
            assertFalse(it, isOpenCodeFreeModel(it, "glm-5.3"))
        }
        assertFalse(isOpenCodeFreeModel("https://notopencode.ai/v1", "big-pickle"))
        assertFalse(isOpenCodeFreeModel("https://openrouter.ai/api/v1", "some-model-free"))
    }

    @Test
    fun onlyTheUsersProvidersAreAllowedInTheRuntime() {
        val rules = OpencodeConfig.ownProvidersOnly().let { list -> (0 until list.length()).map { list.getJSONObject(it) } }
        assertEquals(listOf("*" to "deny", "ollama" to "allow", "natter-*" to "allow"), rules.map { it.getString("resource") to it.getString("effect") })
        fun model(provider: String) = OpencodeModel(id = "m", providerID = provider, name = "m")
        assertEquals(listOf(false, true, true), listOf("opencode", "ollama", "natter-1").map { model(it).isNatterUsable() })
    }

    @Test
    fun oldSessionsWithAFreeModelAreRecognised() {
        fun session(model: String) = OpencodeSession("s", "t", "build", model, 0)
        assertTrue(session("opencode/big-pickle").usedFreeModel)
        assertFalse(session("ollama/qwen").usedFreeModel)
    }

    @Test
    fun everyLicenceInTheListIsInTheApp() {
        val assets = File("src/main/assets")
        LICENCES.forEach { (title, _, file) -> assertTrue(title, File(assets, file).length() > 500) }
        val listed = LICENCES.map { it.third }.toSet()
        listOf("licences", "font_licenses").forEach { folder ->
            File(assets, folder).list().orEmpty().forEach { assertTrue(it, "$folder/$it" in listed) }
        }
    }
}
