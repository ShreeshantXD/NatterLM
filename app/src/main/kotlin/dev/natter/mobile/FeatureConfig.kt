package dev.natter.mobile

import android.content.Context

enum class PersonalityPreset(val label: String, val summary: String, val prompt: String) {
    BALANCED(
        label = "Balanced",
        summary = "Helpful, clear, and adaptable",
        prompt = "",
    ),
    CONCISE(
        label = "Concise",
        summary = "Short, direct answers without fluff",
        prompt = "Keep replies brief, scannable, and direct. Skip filler introductions and repetitive summaries.",
    ),
    CODER(
        label = "Senior Dev",
        summary = "Practical, minimal-diff engineering focus",
        prompt = "Think like a pragmatic senior engineer. Prefer minimal, clean solutions using existing patterns and highlight edge cases or risks concisely.",
    ),
    TEACHER(
        label = "Teacher",
        summary = "Step-by-step explanations with examples",
        prompt = "Explain concepts clearly step by step with concrete examples, checking assumptions and clarifying unfamiliar terms.",
    ),
    DIRECT(
        label = "Blunt",
        summary = "Zero sugarcoating, straight to the point",
        prompt = "Be maximally direct and objective. Point out flaws, wrong premises, and simpler alternatives immediately without padding.",
    ),
}

data class NatterFeatureSettings(
    val liteMode: Boolean = false,
    val agentModeEnabled: Boolean = false,
    val webSearchEnabled: Boolean = false,
    val memoriesEnabled: Boolean = true,
    val autoGenerateMemory: Boolean = false,
    val personalityEnabled: Boolean = false,
    val personalityPreset: PersonalityPreset = PersonalityPreset.BALANCED,
    val customSystemPrompt: String = "",
    val webToolsPromptOverride: String = "",
    val pluginsEnabled: Boolean = false,
    val githubPluginEnabled: Boolean = false,
    val deviceIntegrationsEnabled: Boolean = false,
    val scheduledTasksEnabled: Boolean = false,
    val tokenHeatmapEnabled: Boolean = true,
    val summarizedErrorsEnabled: Boolean = true,
    val activeProjectId: String? = null,
    val agentWorkspaceUri: String? = null,
)

class FeatureSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("natter_features", Context.MODE_PRIVATE)
    private val legacyPrefs = context.applicationContext.getSharedPreferences("natter", Context.MODE_PRIVATE)

    fun load(): NatterFeatureSettings {
        val presetName = prefs.getString("personality_preset", PersonalityPreset.BALANCED.name)
            ?: PersonalityPreset.BALANCED.name
        val preset = runCatching { PersonalityPreset.valueOf(presetName) }.getOrDefault(PersonalityPreset.BALANCED)
        return NatterFeatureSettings(
            liteMode = prefs.getBoolean("lite_mode", false),
            agentModeEnabled = prefs.getBoolean("agent_mode_enabled", false),
            webSearchEnabled = if (prefs.contains("web_search_enabled")) {
                prefs.getBoolean("web_search_enabled", false)
            } else {
                legacyPrefs.getBoolean("web_search_enabled", false)
            },
            memoriesEnabled = if (prefs.contains("memories_enabled")) {
                prefs.getBoolean("memories_enabled", true)
            } else {
                legacyPrefs.getBoolean("use_memories", true)
            },
            autoGenerateMemory = prefs.getBoolean("auto_generate_memory", false),
            personalityEnabled = prefs.getBoolean("personality_enabled", false),
            personalityPreset = preset,
            customSystemPrompt = prefs.getString("custom_system_prompt", null)
                ?: legacyPrefs.getString("custom_system_prompt", "").orEmpty(),
            webToolsPromptOverride = prefs.getString("web_tools_prompt_override", null)
                ?: legacyPrefs.getString("web_tools_prompt_override", "").orEmpty(),
            pluginsEnabled = prefs.getBoolean("plugins_enabled", false),
            githubPluginEnabled = prefs.getBoolean("github_plugin_enabled", false),
            deviceIntegrationsEnabled = prefs.getBoolean("device_integrations_enabled", false),
            scheduledTasksEnabled = prefs.getBoolean("scheduled_tasks_enabled", false),
            tokenHeatmapEnabled = prefs.getBoolean("token_heatmap_enabled", true),
            summarizedErrorsEnabled = prefs.getBoolean("summarized_errors_enabled", true),
            activeProjectId = prefs.getString("active_project_id", null)?.takeIf { it.isNotBlank() },
            agentWorkspaceUri = prefs.getString("agent_workspace_uri", null)?.takeIf { it.isNotBlank() },
        )
    }

    fun save(settings: NatterFeatureSettings) {
        prefs.edit()
            .putBoolean("lite_mode", settings.liteMode)
            .putBoolean("agent_mode_enabled", settings.agentModeEnabled)
            .putBoolean("web_search_enabled", settings.webSearchEnabled)
            .putBoolean("memories_enabled", settings.memoriesEnabled)
            .putBoolean("auto_generate_memory", settings.autoGenerateMemory)
            .putBoolean("personality_enabled", settings.personalityEnabled)
            .putString("personality_preset", settings.personalityPreset.name)
            .putString("custom_system_prompt", settings.customSystemPrompt)
            .putString("web_tools_prompt_override", settings.webToolsPromptOverride)
            .putBoolean("plugins_enabled", settings.pluginsEnabled)
            .putBoolean("github_plugin_enabled", settings.githubPluginEnabled)
            .putBoolean("device_integrations_enabled", settings.deviceIntegrationsEnabled)
            .putBoolean("scheduled_tasks_enabled", settings.scheduledTasksEnabled)
            .putBoolean("token_heatmap_enabled", settings.tokenHeatmapEnabled)
            .putBoolean("summarized_errors_enabled", settings.summarizedErrorsEnabled)
            .putString("active_project_id", settings.activeProjectId ?: "")
            .putString("agent_workspace_uri", settings.agentWorkspaceUri ?: "")
            .apply()

        // Keep legacy keys mirrored for existing preferences callers.
        legacyPrefs.edit()
            .putBoolean("web_search_enabled", settings.webSearchEnabled)
            .putBoolean("use_memories", settings.memoriesEnabled)
            .putString("custom_system_prompt", settings.customSystemPrompt)
            .putString("web_tools_prompt_override", settings.webToolsPromptOverride)
            .apply()
    }
}
