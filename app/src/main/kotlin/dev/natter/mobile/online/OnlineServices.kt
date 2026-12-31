package dev.natter.mobile.online

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import dev.natter.mobile.ApiProviderProfile
import dev.natter.mobile.NatterDialog
import dev.natter.mobile.OpenAiCompatibleBackend
import dev.natter.mobile.isPrivateHost
import java.net.URI

/** A known service: picking it fills the name and address of a new provider. */
internal data class ServicePreset(val name: String, val endpoint: String, val keysUrl: String)

internal val SERVICE_PRESETS = listOf(
    ServicePreset("Groq", "https://api.groq.com/openai/v1", "https://console.groq.com/keys"),
    ServicePreset("Z.ai", "https://api.z.ai/api/paas/v4", "https://z.ai/manage-apikey/apikey-list"),
)

/** Z.ai may have no model list, so its free chat models stand in. */
internal fun builtInModels(endpoint: String, status: Int): List<String>? =
    if (status == 404 && runCatching { URI(endpoint).host }.getOrNull() == "api.z.ai") listOf("glm-4.7-flash", "glm-4.5-flash") else null

internal fun openLink(context: Context, url: String): Boolean =
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.isSuccess

/** The host that needs the user's agreement, or null for an address on the phone or the private network. */
internal fun onlineHost(endpoint: String): String? =
    runCatching { URI(endpoint.trim()).host?.removePrefix("[")?.removeSuffix("]")?.lowercase() }.getOrNull()?.takeUnless(::isPrivateHost)

internal fun agreementKey(endpoint: String): String? = onlineHost(endpoint)?.let { "agreed_$it" }

private fun agreements(context: Context) = context.getSharedPreferences("online_agreements", Context.MODE_PRIVATE)

internal fun needsAgreement(context: Context, endpoint: String): Boolean =
    agreementKey(endpoint)?.let { !agreements(context).getBoolean(it, false) } ?: false

internal fun notAgreedMessage(endpoint: String) =
    "Open NatterLM, send a message to ${onlineHost(endpoint)} and agree, then try again. (Code: AGREE)"

/** The only way the app builds a client for a saved provider: nothing is sent without agreement. */
internal fun providerBackend(context: Context, profile: ApiProviderProfile, apiKey: String) = OpenAiCompatibleBackend(
    profile.endpoint,
    apiKey,
    profile.supportsReasoningEffort,
    freeOnly = profile.freeOnly,
    refusal = { if (needsAgreement(context, profile.endpoint)) notAgreedMessage(profile.endpoint) else null },
)

/** A message waiting for the user's agreement; [send] sends it. */
internal data class AgreementRequest(val name: String, val endpoint: String, val send: () -> Unit)

/** Null when [profile] may be used at once. */
internal fun agreementRequest(context: Context, profile: ApiProviderProfile?, send: () -> Unit): AgreementRequest? =
    profile?.takeIf { needsAgreement(context, it.endpoint) }?.let { AgreementRequest(it.name, it.endpoint, send) }

@Composable
internal fun AgreementDialog(request: AgreementRequest, onClose: () -> Unit) {
    val context = LocalContext.current
    val host = onlineHost(request.endpoint).orEmpty()
    NatterDialog(
        "Send to ${request.name}?", onClose, "Agree",
        {
            agreementKey(request.endpoint)?.let { agreements(context).edit().putBoolean(it, true).apply() }
            onClose()
            request.send()
        },
        "Your messages go to ${request.name} ($host). So do your chats, attached files and what tools read. The service's own terms apply.",
        dismissLabel = "Not now",
    )
}
