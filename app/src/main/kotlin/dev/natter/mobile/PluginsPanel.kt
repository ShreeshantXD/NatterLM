package dev.natter.mobile

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import dev.natter.mobile.integrations.CALENDAR_PERMISSIONS
import dev.natter.mobile.integrations.CalendarChangeEventTool
import dev.natter.mobile.integrations.CalendarCreateEventTool
import dev.natter.mobile.integrations.CalendarUpcomingTool
import dev.natter.mobile.integrations.CancelAlarmTool
import dev.natter.mobile.integrations.ContactsSearchTool
import dev.natter.mobile.integrations.DocumentFiles
import dev.natter.mobile.integrations.EmailComposeTool
import dev.natter.mobile.integrations.EmailReadTool
import dev.natter.mobile.integrations.EmailSearchTool
import dev.natter.mobile.integrations.EmailSendTool
import dev.natter.mobile.integrations.ListAlarmsTool
import dev.natter.mobile.integrations.MailAccount
import dev.natter.mobile.integrations.MailAccounts
import dev.natter.mobile.integrations.Mailbox
import dev.natter.mobile.integrations.SetAlarmTool
import dev.natter.mobile.integrations.SetTimerTool
import dev.natter.mobile.integrations.mailAddresses
import dev.natter.mobile.plugins.GitHubApiClient
import dev.natter.mobile.plugins.GitHubCommentIssueTool
import dev.natter.mobile.plugins.GitHubCreateIssueTool
import dev.natter.mobile.plugins.GitHubListIssuesTool
import dev.natter.mobile.plugins.GitHubListReposTool
import dev.natter.mobile.plugins.GitHubReadFileTool
import dev.natter.mobile.tasks.ListTasksTool
import dev.natter.mobile.tasks.ScheduleTaskTool
import dev.natter.mobile.tools.Tool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Context.allowed(permissions: Array<String>) = permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

private val CONTACTS_PERMISSION = arrayOf(Manifest.permission.READ_CONTACTS)

/** The tools of the plugins that are on, and allowed by Android. */
internal fun pluginTools(context: Context, plugins: Set<Plugin>, gitHub: GitHubApiClient, documents: DocumentFiles, incognito: Boolean): List<Tool> = buildList {
    // The simplest first: a model on the phone only gets a few.
    if (Plugin.CLOCK in plugins) add(SetTimerTool(context))
    if (Plugin.CALENDAR in plugins && context.allowed(CALENDAR_PERMISSIONS)) addAll(listOf(CalendarUpcomingTool(context), CalendarCreateEventTool(context), CalendarChangeEventTool(context)))
    if (Plugin.CONTACTS in plugins && context.allowed(CONTACTS_PERMISSION)) add(ContactsSearchTool(context))
    if (Plugin.EMAIL in plugins) {
        val account = MailAccounts.load(SecureTokenStore(context))
        if (account == null) add(EmailComposeTool(context)) else addAll(listOf(EmailSearchTool(account), EmailReadTool(account), EmailSendTool(account, documents)))
    }
    // An incognito chat leaves nothing behind, and a task keeps its text.
    if (Plugin.TASKS in plugins && !incognito) addAll(listOf(ScheduleTaskTool(context), ListTasksTool(context)))
    if (Plugin.GITHUB in plugins) addAll(listOf(GitHubListReposTool(gitHub), GitHubReadFileTool(gitHub), GitHubListIssuesTool(gitHub), GitHubCreateIssueTool(gitHub), GitHubCommentIssueTool(gitHub)))
    if (Plugin.CLOCK in plugins) addAll(listOf(SetAlarmTool(context), CancelAlarmTool(context), ListAlarmsTool(context)))
}

@Composable
internal fun PluginsPanel(
    plugins: Set<Plugin>,
    onChange: (Set<Plugin>) -> Unit,
    gitHub: GitHubApiClient,
    onTasks: () -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: (() -> Unit)?,
) {
    val context = LocalContext.current
    val secrets = remember { SecureTokenStore(context) }
    var mail by remember { mutableStateOf(MailAccounts.load(secrets)) }
    var gitHubKey by remember { mutableStateOf(secrets.hasToken("github_pat")) }
    var mailOpen by remember { mutableStateOf(false) }
    var gitHubOpen by remember { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf<Plugin?>(null) }
    var refused by rememberSaveable { mutableStateOf<Plugin?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        asking?.let { if (answers.isNotEmpty() && answers.values.all { granted -> granted }) onChange(plugins + it) else refused = it }
        asking = null
    }
    fun switch(plugin: Plugin, on: Boolean, needs: Array<String> = emptyArray()) {
        refused = null
        if (on && !context.allowed(needs)) { asking = plugin; permission.launch(needs) } else onChange(if (on) plugins + plugin else plugins - plugin)
    }
    // Android can take a permission away again, so on means both.
    fun on(plugin: Plugin, needs: Array<String> = emptyArray()) = plugin in plugins && context.allowed(needs)

    NatterPanel("Plugins", onDismiss, subtitle = "What Natter can use in your chats", onCloseAll = onCloseAll) {
        PanelGroup {
            PanelSwitchRow("Alarms and timers", "Set, change and turn off alarms in your Clock app", on(Plugin.CLOCK)) { switch(Plugin.CLOCK, it) }
            PanelSwitchRow("Calendar", "See, add, change and delete events, including Google Calendar", on(Plugin.CALENDAR, CALENDAR_PERMISSIONS)) { switch(Plugin.CALENDAR, it, CALENDAR_PERMISSIONS) }
            PanelSwitchRow("Contacts", "Find phone numbers and email addresses", on(Plugin.CONTACTS, CONTACTS_PERMISSION)) { switch(Plugin.CONTACTS, it, CONTACTS_PERMISSION) }
            PanelSwitchRow("Email", mail?.let { "Search, read and send as ${it.address}" } ?: "Opens drafts in your mail app", on(Plugin.EMAIL)) { switch(Plugin.EMAIL, it) }
            PanelSwitchRow("Scheduled tasks", "Let the AI do something at a set time", on(Plugin.TASKS)) { switch(Plugin.TASKS, it) }
            PanelSwitchRow("GitHub", "Read repositories and issues, and write issues", on(Plugin.GITHUB)) { switch(Plugin.GITHUB, it); if (it && !gitHubKey) gitHubOpen = true }
        }
        if (refused != null) {
            PanelNote("Android did not give Natter this permission. If no question appeared, allow it in the phone's settings.", error = true)
            PanelButton("Open phone settings", { context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }, kind = PanelButtonKind.QUIET)
        }
        PanelGroup {
            PanelRow("Email account", subtitle = mail?.address ?: "Connect one to search, read and send", icon = Icons.Outlined.Mail, opensPanel = true, onClick = { mailOpen = true })
            PanelRow("GitHub key", subtitle = if (gitHubKey) "Saved" else "Needed for your own repositories", icon = Icons.Outlined.Code, opensPanel = true, onClick = { gitHubOpen = true })
            PanelRow("Your scheduled tasks", icon = Icons.Outlined.Schedule, opensPanel = true, onClick = onTasks)
        }
        PanelNote("What a plugin reads is sent to the model you chat with. With an online model, that means its provider. Natter asks you before it sends, adds, changes or deletes anything.")
    }
    if (mailOpen) MailPanel(mail, onSaved = { account ->
        MailAccounts.save(secrets, account)
        mail = account
        if (account != null) onChange(plugins + Plugin.EMAIL)
        mailOpen = false
    }, onDismiss = { mailOpen = false })
    if (gitHubOpen) GitHubPanel(gitHubKey, gitHub, onSave = { secrets.saveToken("github_pat", it); gitHubKey = it.isNotBlank() }, onDismiss = { gitHubOpen = false })
}

private fun open(context: Context, address: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) }.onFailure { Toast.makeText(context, "No browser found", Toast.LENGTH_SHORT).show() }
}

@Composable
private fun MailPanel(account: MailAccount?, onSaved: (MailAccount?) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var address by rememberSaveable { mutableStateOf(account?.address.orEmpty()) }
    // Not saved with the screen, because it is a password.
    var password by remember { mutableStateOf("") }
    var incoming by rememberSaveable { mutableStateOf(account?.incoming.orEmpty()) }
    var outgoing by rememberSaveable { mutableStateOf(account?.outgoing.orEmpty()) }
    var servers by rememberSaveable { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val domain = address.substringAfterLast('@', "").trim().lowercase()
    fun connect() {
        error = null
        val clean = runCatching { mailAddresses(address).single() }.getOrElse { error = "Enter your full email address."; return }
        val known = MailAccounts.servers(clean)
        if (known == null) { error = "Microsoft does not let apps sign in with a password. Emails to and from this address can only be drafted in your mail app."; return }
        // Google shows app passwords in groups of four letters.
        val secret = if (known.first == "imap.gmail.com") password.filterNot(Char::isWhitespace) else password.trim()
        val candidate = MailAccount(clean, secret, incoming.trim().takeIf { servers && it.isNotEmpty() } ?: known.first, outgoing.trim().takeIf { servers && it.isNotEmpty() } ?: known.second)
        working = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { Mailbox(candidate).check() }
                onSaved(candidate)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "This account could not be connected. (Code: MAIL)"
            } finally {
                working = false
            }
        }
    }
    NatterPanel("Email account", onDismiss, subtitle = account?.address ?: "Not connected", footer = {
        PanelButton("Connect", ::connect, enabled = address.isNotBlank() && password.isNotBlank(), loading = working)
    }) {
        PanelField(address, { address = it }, "Email address", "you@gmail.com", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        PanelField(password, { password = it }, "App password", password = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        PanelNote("This is a separate password your provider makes for one app, not your normal one. For Gmail, 2-Step Verification has to be on. It is stored encrypted on this phone, and you can cancel it at your provider at any time.")
        val help = when (domain) {
            "gmail.com", "googlemail.com", "" -> "https://myaccount.google.com/apppasswords"
            "icloud.com", "me.com", "mac.com" -> "https://account.apple.com"
            "yahoo.com", "yahoo.in", "yahoo.co.in", "ymail.com" -> "https://login.yahoo.com/account/security"
            else -> null
        }
        PanelGroup {
            if (help != null) PanelRow("Get an app password", subtitle = Uri.parse(help).host, icon = Icons.Outlined.OpenInBrowser, onClick = { open(context, help) })
            PanelSwitchRow("Enter the servers myself", "Only if connecting does not work", servers) { servers = it }
        }
        if (servers) {
            PanelField(incoming, { incoming = it }, "Incoming server (IMAP, port 993)", "imap.example.com")
            PanelField(outgoing, { outgoing = it }, "Outgoing server (SMTP, port 465)", "smtp.example.com")
        }
        error?.let { PanelNote(it, error = true) }
        if (account != null) PanelButton("Disconnect", { onSaved(null) }, kind = PanelButtonKind.DANGER)
    }
}

@Composable
private fun GitHubPanel(saved: Boolean, api: GitHubApiClient, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    fun check() {
        working = true
        scope.launch {
            result = try { "Connected as ${api.verifyAccount()}" to false } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { plainError(failure) to true } finally { working = false }
        }
    }
    NatterPanel("GitHub key", onDismiss, subtitle = if (saved) "Saved" else "Not set", footer = {
        PanelButton("Save", { onSave(key.trim()); key = ""; check() }, enabled = key.isNotBlank(), loading = working)
    }) {
        PanelField(key, { key = it }, "Personal access token", "github_pat_…", password = true)
        PanelNote("Without a key, Natter can only read public repositories.")
        PanelGroup { PanelRow("Make a key", subtitle = "github.com", icon = Icons.Outlined.OpenInBrowser, onClick = { open(context, "https://github.com/settings/personal-access-tokens") }) }
        result?.let { (text, error) -> PanelNote(text, error) }
        if (saved) PanelButton("Remove", { onSave(""); result = null }, kind = PanelButtonKind.DANGER)
    }
}
