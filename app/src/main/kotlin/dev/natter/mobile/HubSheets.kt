package dev.natter.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.natter.mobile.tools.ToolApprovalRequest

private val SheetShape12 = RoundedCornerShape(12.dp)

@Composable
fun ToolApprovalDialog(
    approval: ToolApprovalRequest,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    NatterDialog(approval.title, onDeny, "Approve", onApprove, dismissLabel = "Deny") {
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(toolLook(approval.toolName, approval.title.trimEnd('?')).icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(approval.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!approval.diffPreview.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = SheetShape12,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                    ) {
                        // A new file is shown as it reads; only changes are shown as added and removed lines.
                        if (approval.toolName.startsWith("email_") || approval.toolName == "schedule_task") Text(approval.diffPreview, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall)
                        else if (approval.toolName == "create_document") Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) { MarkdownMessage(approval.diffPreview, onCopyCode = {}) }
                        else Column(Modifier.padding(10.dp).horizontalScroll(rememberScrollState())) {
                            approval.diffPreview.lines().forEach { line ->
                                val color = when {
                                    line.startsWith("+") && !line.startsWith("+++") -> if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF15803D) else Color(0xFF4ADE80)
                                    line.startsWith("-") && !line.startsWith("---") -> MaterialTheme.colorScheme.error
                                    line.startsWith("@@") -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurface
                                }
                                Text(
                                    line,
                                    color = color,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                                )
                            }
                        }
                    }
                }
            }
    }
}
