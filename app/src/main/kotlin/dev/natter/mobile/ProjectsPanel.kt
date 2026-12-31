package dev.natter.mobile

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.util.UUID

private fun chats(count: Int) = "$count chat${if (count == 1) "" else "s"}"

/** The last folder of a picked tree, such as "Notes" from `primary:Documents/Notes`. */
internal fun folderName(treePath: String?): String = treePath.orEmpty().trimEnd('/').substringAfterLast('/').substringAfterLast(':').ifBlank { "Whole storage" }

/** Chats that share instructions and, if wanted, a folder. */
@Composable
internal fun ProjectsPanel(
    projects: List<LocalProject>,
    conversations: List<LocalConversation>,
    onSave: (LocalProject) -> Unit,
    onDelete: (LocalProject) -> Unit,
    onNewChat: (LocalProject) -> Unit,
    onOpenChat: (LocalConversation) -> Unit,
    onDismiss: () -> Unit,
) {
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    NatterPanel("Projects", onDismiss, "Chats that share instructions and a folder", footer = {
        PanelButton("New project", { creating = true }, icon = Icons.Outlined.Add)
    }) {
        if (projects.isEmpty()) PanelNote("No projects yet. Make one for a course, a trip or a piece of work.")
        else PanelGroup {
            projects.forEach { project ->
                PanelRow(
                    project.name,
                    subtitle = chats(conversations.count { it.projectId == project.id }) + project.workspaceUri?.let { " · ${folderName(Uri.parse(it).lastPathSegment)}" }.orEmpty(),
                    icon = Icons.Outlined.Folder, opensPanel = true, onClick = { opened = project.id },
                )
            }
        }
    }
    val project = projects.firstOrNull { it.id == opened }
    if (creating || project != null) ProjectPanel(
        project, conversations.filter { project != null && it.projectId == project.id }, onSave,
        onDelete = { opened = null; onDelete(it) },
        onNewChat = onNewChat,
        onOpenChat = onOpenChat,
        onDismiss = { creating = false; opened = null },
        onCloseAll = onDismiss,
    )
}

@Composable
private fun ProjectPanel(
    project: LocalProject?,
    conversations: List<LocalConversation>,
    onSave: (LocalProject) -> Unit,
    onDelete: (LocalProject) -> Unit,
    onNewChat: (LocalProject) -> Unit,
    onOpenChat: (LocalConversation) -> Unit,
    onDismiss: () -> Unit,
    onCloseAll: () -> Unit,
) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(project?.name.orEmpty()) }
    var instructions by rememberSaveable { mutableStateOf(project?.instructions.orEmpty()) }
    var folder by rememberSaveable { mutableStateOf(project?.workspaceUri) }
    var problem by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }.onSuccess { folder = uri.toString(); problem = null }.onFailure { problem = "This folder can't be used. Pick another one. (Code: FOLDER)" }
    }
    fun edited() = (project ?: LocalProject(UUID.randomUUID().toString(), "")).copy(name = name.trim(), instructions = instructions.trim(), workspaceUri = folder)
    fun startChat() { val saved = edited(); if (saved != project) onSave(saved); onNewChat(saved) }
    NatterPanel(project?.name ?: "New project", onDismiss, onCloseAll = onCloseAll, footer = {
        if (project == null) PanelButton("Create project", ::startChat, enabled = name.isNotBlank())
        else PanelButtonPair(
            { PanelButton("Save", { onSave(edited()); onDismiss() }, it, PanelButtonKind.QUIET, enabled = name.isNotBlank() && edited() != project) },
            { PanelButton("New chat", ::startChat, it, enabled = name.isNotBlank(), icon = Icons.Outlined.Add) },
        )
    }) {
        PanelField(name, { name = it.take(80) }, "Name", "Biology course")
        PanelField(instructions, { instructions = it.take(4_000) }, "Instructions for these chats", "Explain things simply and quiz me at the end.", minLines = 3, maxLines = 8)
        PanelLabel("Folder")
        problem?.let { PanelNote(it, error = true) }
        PanelGroup {
            PanelRow(folder?.let { folderName(Uri.parse(it).lastPathSegment) } ?: "Link a folder", subtitle = if (folder == null) "The model can then read its text files" else "Tap to pick another one", icon = Icons.Outlined.Folder, onClick = { picker.launch(null) })
            if (folder != null) PanelRow("Unlink the folder", subtitle = "Its files stay where they are", icon = Icons.Outlined.FolderOff, onClick = { folder = null })
        }
        PanelNote("Natter asks before it changes a file. What it reads goes to the model you use. Models on this phone can't use the folder.")
        if (conversations.isNotEmpty()) {
            PanelLabel("Chats")
            PanelGroup { conversations.forEach { chat -> PanelRow(chat.title, icon = Icons.Outlined.ChatBubbleOutline, onClick = { onOpenChat(chat) }) } }
        }
        if (project != null) PanelButton("Delete project", { deleting = true }, kind = PanelButtonKind.DANGER)
    }
    if (deleting && project != null) NatterDialog(
        "Delete this project?", { deleting = false }, "Delete", { deleting = false; onDelete(project) },
        "“${project.name}” and its instructions will be removed. Its chats and the files in its folder stay.", destructive = true,
    )
}

/** Puts an existing chat in a project, or takes it out. */
@Composable
internal fun MoveChatDialog(projects: List<LocalProject>, current: String?, onMove: (String?) -> Unit, onDismiss: () -> Unit) {
    var chosen by remember { mutableStateOf(current) }
    NatterDialog("Move to project", onDismiss, "Move", { onMove(chosen) }, confirmEnabled = chosen != current) {
        PanelGroup { (listOf<Pair<String?, String>>(null to "No project") + projects.map { it.id to it.name }).forEach { (id, name) -> PanelRow(name, chosen = chosen == id, onClick = { chosen = id }) } }
    }
}
