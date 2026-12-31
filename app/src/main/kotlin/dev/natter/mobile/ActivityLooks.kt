package dev.natter.mobile

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import dev.natter.mobile.icons.outlined.CalendarMonth
import dev.natter.mobile.icons.outlined.Checklist
import dev.natter.mobile.icons.outlined.Contacts
import dev.natter.mobile.icons.outlined.Description
import dev.natter.mobile.icons.outlined.EditNote
import dev.natter.mobile.icons.outlined.Event
import dev.natter.mobile.icons.outlined.Extension
import dev.natter.mobile.icons.outlined.FolderOpen
import dev.natter.mobile.icons.outlined.Groups
import dev.natter.mobile.icons.outlined.Mail
import dev.natter.mobile.icons.outlined.NoteAdd
import dev.natter.mobile.icons.outlined.Schedule
import dev.natter.mobile.icons.outlined.Search
import dev.natter.mobile.icons.outlined.Share
import dev.natter.mobile.icons.outlined.Slideshow
import dev.natter.mobile.icons.outlined.TableChart
import dev.natter.mobile.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** How a tool is shown to people: a picture, and plain words while it runs and once it is done. */
internal class ToolLook(val icon: ImageVector, val running: String, val done: String)

/** [name] is a chat tool, or the short kind NatterCode gives its tools. [target] is what it works on. */
internal fun toolLook(name: String, target: String = ""): ToolLook = when (name) {
    "web_search" -> ToolLook(Icons.Outlined.TravelExplore, "Looking online", "Looked online")
    "web_fetch", "web" -> ToolLook(Icons.Outlined.Language, "Reading a web page", "Read a web page")
    "memory" -> ToolLook(Icons.Outlined.BookmarkAdded, "Updating memory", "Memory updated")
    "create_document" -> when (target.substringAfterLast('.').lowercase()) {
        "pptx", "ppt" -> ToolLook(Icons.Outlined.Slideshow, "Designing your slides", "Made your slides")
        "xlsx", "xls", "csv" -> ToolLook(Icons.Outlined.TableChart, "Building your spreadsheet", "Made your spreadsheet")
        "pdf" -> ToolLook(Icons.Outlined.PictureAsPdf, "Laying out your PDF", "Made your PDF")
        else -> ToolLook(Icons.Outlined.Description, "Writing your document", "Wrote your document")
    }
    "edit_document" -> ToolLook(Icons.Outlined.EditNote, "Updating your file", "Updated your file")
    "read_document" -> ToolLook(Icons.Outlined.FindInPage, "Reading your file", "Read your file")
    "contacts_search" -> ToolLook(Icons.Outlined.Contacts, "Checking your contacts", "Checked your contacts")
    "calendar_upcoming" -> ToolLook(Icons.Outlined.CalendarMonth, "Checking your calendar", "Checked your calendar")
    "calendar_create_event" -> ToolLook(Icons.Outlined.Event, "Adding to your calendar", "Added to your calendar")
    "calendar_change_event" -> ToolLook(Icons.Outlined.Event, "Changing your calendar", "Changed your calendar")
    "email_search" -> ToolLook(Icons.Outlined.Mail, "Looking through your emails", "Looked through your emails")
    "email_read" -> ToolLook(Icons.Outlined.Mail, "Reading an email", "Read an email")
    "email_send" -> ToolLook(Icons.AutoMirrored.Outlined.Send, "Sending an email", "Sent an email")
    "cancel_alarm" -> ToolLook(Icons.Outlined.AlarmOff, "Turning off an alarm", "Turned off an alarm")
    "list_alarms" -> ToolLook(Icons.Outlined.Alarm, "Checking your alarms", "Checked your alarms")
    "schedule_task" -> ToolLook(Icons.Outlined.Schedule, "Scheduling a task", "Scheduled a task")
    "scheduled_tasks" -> ToolLook(Icons.Outlined.Schedule, "Checking your scheduled tasks", "Checked your scheduled tasks")
    "email_compose" -> ToolLook(Icons.Outlined.Mail, "Drafting an email", "Drafted an email")
    "set_timer" -> ToolLook(Icons.Outlined.Timer, "Setting a timer", "Set a timer")
    "set_alarm" -> ToolLook(Icons.Outlined.Alarm, "Setting an alarm", "Set an alarm")
    "github_list_repos" -> ToolLook(Icons.Outlined.AccountTree, "Finding your repositories", "Found your repositories")
    "github_read_file" -> ToolLook(Icons.Outlined.Code, "Reading from GitHub", "Read from GitHub")
    "github_list_issues" -> ToolLook(Icons.Outlined.BugReport, "Checking GitHub issues", "Checked GitHub issues")
    "github_create_issue" -> ToolLook(Icons.Outlined.BugReport, "Opening an issue", "Opened an issue")
    "github_comment_issue" -> ToolLook(Icons.Outlined.ModeComment, "Posting a comment", "Posted a comment")
    "workspace_list", "list" -> ToolLook(Icons.Outlined.FolderOpen, "Looking through folders", "Looked through folders")
    "workspace_read", "read" -> ToolLook(Icons.Outlined.Description, "Reading a file", "Read a file")
    "workspace_grep", "search" -> ToolLook(Icons.Outlined.Search, "Searching your files", "Searched your files")
    "workspace_write", "write" -> ToolLook(Icons.Outlined.NoteAdd, "Writing a file", "Wrote a file")
    "workspace_edit", "edit" -> ToolLook(Icons.Outlined.EditNote, "Editing a file", "Edited a file")
    "shell" -> ToolLook(Icons.Outlined.Terminal, "Running a command", "Ran a command")
    "tasks" -> ToolLook(Icons.Outlined.Checklist, "Updating the plan", "Updated the plan")
    "agent" -> ToolLook(Icons.Outlined.Groups, "Working with a helper agent", "Got help from an agent")
    "question" -> ToolLook(Icons.AutoMirrored.Outlined.HelpOutline, "Waiting for your answer", "Asked you a question")
    "skill" -> ToolLook(Icons.Outlined.School, "Learning a skill", "Used a skill")
    else -> name.replace(Regex("[_\\-.]+"), " ").trim().ifEmpty { "a tool" }.let { ToolLook(Icons.Outlined.Extension, "Using $it", "Used $it") }
}

private const val TURN = (2 * PI).toFloat()

private const val GRID = 5

/** One dot of a matrix. [light] runs from 0 (resting) to 1 (lit); lit dots are brighter and a little larger. */
private fun DrawScope.matrixDot(column: Int, row: Int, gap: Float, light: Float, dim: Color, lit: Color) = drawCircle(
    lerp(dim, lit, light),
    radius = gap * (0.25f + 0.17f * light),
    center = Offset((column + 0.5f) * gap, (row + 0.5f) * gap),
    alpha = 0.2f + 0.8f * light,
)

@Composable
private fun matrixClock(millis: Int) =
    rememberInfiniteTransition(label = "dot matrix").animateFloat(0f, 1f, infiniteRepeatable(tween(millis, easing = LinearEasing)), label = "dot matrix clock")

/**
 * A small dot matrix, square with its corner dots left out. While thinking, light winds outwards in a spiral; while a tool
 * works, it sweeps across. Everything moves in the draw phase from one clock, so a frame costs 21 circles and no layout.
 */
@Composable
internal fun ThinkingMatrix(working: Boolean = false) {
    val lit = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val clock = matrixClock(1_900)
    val sweep = animateFloatAsState(if (working) 1f else 0f, tween(450), label = "dot matrix pattern")
    Canvas(Modifier.size(20.dp)) {
        val middle = (GRID - 1) / 2
        for (row in 0 until GRID) for (column in 0 until GRID) {
            val x = column - middle
            val y = row - middle
            if (abs(x) == middle && abs(y) == middle) continue
            val spiral = atan2(y.toFloat(), x.toFloat()) / TURN + hypot(x.toFloat(), y.toFloat()) * 0.22f
            val across = (column + row * 0.45f) / (GRID * 1.45f)
            fun wave(place: Float) = (0.5f + 0.5f * cos(TURN * (clock.value - place))).pow(2.4f)
            matrixDot(column, row, size.width / GRID, wave(spiral) * (1 - sweep.value) + wave(across) * sweep.value, dim, lit)
        }
    }
}

private const val LOADER_COLUMNS = 25

/** The dot matrix as a wide loader: a ribbon of light flows through the dots from left to right and fades out at both ends. */
@Composable
internal fun LoadingMatrix(label: String, modifier: Modifier = Modifier) {
    val lit = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val clock = matrixClock(2_600)
    Canvas(modifier.size(150.dp, 30.dp).semantics { contentDescription = label; progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        for (column in 0 until LOADER_COLUMNS) {
            val x = (column + 0.5f) / LOADER_COLUMNS
            // Whole turns of the clock, so the loop has no visible seam.
            val height = (GRID - 1) / 2f * (1 + 0.85f * sin(TURN * (x * 1.25f - clock.value)))
            val crest = 0.35f + 0.65f * (0.5f + 0.5f * cos(TURN * (x * 0.8f - clock.value))).pow(1.6f)
            val edge = sin(PI.toFloat() * x).pow(0.6f)
            for (row in 0 until GRID) {
                val away = row - height
                matrixDot(column, row, size.width / LOADER_COLUMNS, exp(-away * away * 0.9f) * crest * edge, dim, lit)
            }
        }
    }
}

/** Shades what scrolls behind the message box, from clear above it to the plain background below. */
@Composable
internal fun Modifier.messageBoxShade(): Modifier {
    val shade = MaterialTheme.colorScheme.background
    return drawBehind {
        val above = 32.dp.toPx()
        drawRect(
            Brush.verticalGradient(0f to shade.copy(alpha = 0f), 0.35f to shade.copy(alpha = 0.8f), 1f to shade, startY = -above, endY = size.height),
            topLeft = Offset(0f, -above),
            size = Size(size.width, size.height + above),
        )
    }
}

private val shimmerEase = CubicBezierEasing(0.45f, 0f, 0.35f, 1f)
// A cosine falloff has no visible edge. With more than 8 stops Android would draw the gradient through a texture.
private val shimmerFalloff = List(7) { (it / 6f) to (0.5f - 0.5f * cos(TURN * it / 6f)) }

/** Text with a soft light passing over it, then a short rest. */
@Composable
internal fun ActiveShimmerLabel(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelLarge,
    fontWeight: FontWeight = FontWeight.Medium,
) {
    val highlight = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    val light = rememberInfiniteTransition(label = "activity shimmer").animateFloat(
        0f, 1f,
        infiniteRepeatable(keyframes {
            durationMillis = 2_300
            0f at 0 using shimmerEase
            1f at 1_750
        }),
        label = "activity shimmer light",
    )
    Text(
        text,
        // The light is read only while drawing, so each frame repaints the label without laying out the text again.
        modifier = modifier
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithCache {
                val beam = (size.width * 0.6f).coerceIn(56.dp.toPx(), 150.dp.toPx())
                val brush = Brush.linearGradient(
                    *shimmerFalloff.map { (stop, strength) -> stop to lerp(muted, highlight, strength) }.toTypedArray(),
                    start = Offset.Zero,
                    end = Offset(beam, size.height * 0.6f),
                )
                // The gradient is made once and only moved.
                onDrawWithContent {
                    drawContent()
                    val start = light.value * (size.width + beam) - beam
                    translate(left = start) { drawRect(brush, topLeft = Offset(-start, 0f), blendMode = BlendMode.SrcIn) }
                }
            },
        color = muted,
        style = style,
        fontWeight = fontWeight,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun documentKind(extension: String): Pair<String, Color> = when (extension) {
    "pptx" -> "Slides" to Color(0xFFD9653B)
    "xlsx", "csv" -> "Spreadsheet" to Color(0xFF2E9E6B)
    "pdf" -> "PDF" to Color(0xFFD9485A)
    "docx" -> "Document" to Color(0xFF3B7DD8)
    "html" -> "Web page" to Color(0xFF8A63D2)
    else -> "Text file" to Color(0xFF7A8490)
}

/** A file the reply made, ready to open or share. */
@Composable
internal fun DocumentCard(file: File) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val (kind, tint) = documentKind(file.extension)
    var open by remember(file) { mutableStateOf(false) }
    if (open) DocumentViewer(file) { open = false }
    fun orSay(done: Boolean, message: String) { if (!done) android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show() }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(natterShape(18.dp)).background(colors.surfaceVariant)
            .clickable(onClickLabel = "Open") { open = true }
            .heightIn(min = 68.dp).padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(natterShape(13.dp)).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(toolLook("create_document", file.name).icon, contentDescription = null, tint = tint, modifier = Modifier.size(23.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(file.name, color = colors.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text("$kind · tap to open", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1)
        }
        IconButton(onClick = { orSay(shareLocalFile(context, file), "Could not share ${file.name}") }) {
            Icon(Icons.Outlined.Share, contentDescription = "Share ${file.name}", tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}
