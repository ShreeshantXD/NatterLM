// Turns artwork of the Mono icon theme (GPL-3.0, github.com/witalihirsch/Mono-icon-theme) into Compose icons.
// The icons keep the names of the Material ones, so a screen only changes its import.
// Usage: node scripts/convert-mono-icons.mjs <folder with the theme>
import { readdirSync, readFileSync, writeFileSync, mkdirSync, rmSync } from 'node:fs'
import { join, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

const ICONS = {
  'filled': {
    Add: 'list-add', ArrowDownward: 'go-down', Bookmark: 'user-bookmarks', BookmarkBorder: 'user-bookmarks', Check: 'object-select',
    Checklist: 'view-list-bullet', ContentCopy: 'edit-copy', Delete: 'user-trash', Description: 'x-office-document',
    Download: 'folder-download', Edit: 'document-edit', ExpandLess: 'pan-up', ExpandMore: 'pan-down', Extension: 'application-x-addon',
    Folder: 'folder', FolderOpen: 'folder-open', Image: 'image-x-generic', Info: 'help-about', Laptop: 'computer', Menu: 'open-menu',
    MoreVert: 'view-more', Palette: 'applications-graphics', Pause: 'media-playback-pause', PhoneAndroid: 'phone', PhotoCamera: 'camera-photo',
    PlayArrow: 'media-playback-start', PowerSettingsNew: 'system-shutdown', Refresh: 'view-refresh', Search: 'edit-find',
    Settings: 'applications-system', Stop: 'media-playback-stop', Storage: 'drive-harddisk', Terminal: 'utilities-terminal',
    VisibilityOff: 'view-conceal', Wifi: 'network-wireless',
  },
  'outlined': {
    Add: 'list-add', CalendarMonth: 'x-office-calendar', Checklist: 'view-list-bullet',
    Contacts: 'x-office-address-book', Delete: 'user-trash', Description: 'x-office-document', Event: 'x-office-calendar',
    EditNote: 'document-edit', Extension: 'application-x-addon', Folder: 'folder', FolderOpen: 'folder-open',
    Groups: 'system-users', History: 'document-open-recent', Mail: 'mail-unread', NoteAdd: 'document-new',
    PlayArrow: 'media-playback-start', Schedule: 'preferences-system-time', Search: 'edit-find', Share: 'emblem-shared', Slideshow: 'x-office-presentation',
    Storage: 'drive-harddisk', TableChart: 'x-office-spreadsheet', Terminal: 'utilities-terminal',
  },
  'automirrored.filled': { ArrowBack: 'go-previous', InsertDriveFile: 'text-x-generic', KeyboardArrowRight: 'go-next' },
  'automirrored.outlined': { Redo: 'edit-redo', Undo: 'edit-undo' },
}
const RECEIVER = { 'filled': 'Icons.Filled', 'outlined': 'Icons.Outlined', 'automirrored.filled': 'Icons.AutoMirrored.Filled', 'automirrored.outlined': 'Icons.AutoMirrored.Outlined' }

const theme = process.argv[2]
if (!theme) throw new Error('Say where the Mono icon theme is.')
const files = new Map()
for (const file of readdirSync(theme, { recursive: true })) {
  const name = String(file).replaceAll('\\', '/').split('/').pop()
  if (name.endsWith('-symbolic.svg') && !files.has(name)) files.set(name, join(theme, String(file)))
}

function paths(icon) {
  const file = files.get(`${icon}-symbolic.svg`)
  if (!file) throw new Error(`${icon} is not in the theme`)
  // Clips only cut at the edge of the icon, and groups only carry the colour.
  const svg = readFileSync(file, 'utf8').replace(/<defs>.*?<\/defs>/gs, '')
  const box = svg.match(/viewBox="0 0 ([\d.]+) ([\d.]+)"/)?.slice(1) ?? ['width', 'height'].map((side) => svg.match(new RegExp(`${side}="([\\d.]+)`))[1])
  if (box.some((side) => Math.abs(side - 16) > 1) || /<(circle|rect|use|mask|ellipse|polygon)\b|stroke=|transform=/.test(svg)) throw new Error(`${icon} needs more than plain paths`)
  return [...svg.matchAll(/<path\b[^>]*>/g)].map(([tag]) => ({
    d: tag.match(/\bd="([^"]+)"/)[1].replace(/\s+/g, ' '),
    evenOdd: /fill-rule="evenodd"/.test(tag),
    alpha: Number(tag.match(/fill-opacity="([\d.]+)"/)?.[1] ?? 1),
  }))
}

const root = join(dirname(fileURLToPath(import.meta.url)), '..', 'app/src/main/kotlin/dev/natter/mobile/icons')
rmSync(root, { recursive: true, force: true })
const failed = []
for (const [style, icons] of Object.entries(ICONS)) {
  const mirrored = style.startsWith('automirrored')
  const blocks = []
  for (const [name, source] of Object.entries(icons)) {
    let shapes
    try { shapes = paths(source) } catch (error) { failed.push(`${style}.${name}: ${error.message}`); continue }
    const field = name[0].toLowerCase() + name.slice(1)
    blocks.push(`private val ${field}Icon by lazy {\n    monoIcon("${name}"${mirrored ? ', mirrored = true' : ''}) {\n${shapes.map((s) => `        shape("${s.d}"${s.evenOdd ? ', evenOdd = true' : ''}${s.alpha < 1 ? `, alpha = ${s.alpha}f` : ''})`).join('\n')}\n    }\n}\nval ${RECEIVER[style]}.${name}: ImageVector get() = ${field}Icon\n`)
  }
  const folder = join(root, ...style.split('.'))
  mkdirSync(folder, { recursive: true })
  writeFileSync(join(folder, 'MonoIcons.kt'), `// Made by scripts/convert-mono-icons.mjs, don't edit. Artwork: Mono icon theme, GPL-3.0, see licences/mono-icons.txt.
@file:Suppress("UnusedReceiverParameter")

package dev.natter.mobile.icons.${style}

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import dev.natter.mobile.icons.monoIcon
import dev.natter.mobile.icons.shape

${blocks.join('\n')}`)
}
writeFileSync(join(root, 'MonoIcon.kt'), `package dev.natter.mobile.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** A 16-unit icon with the same margin as a Material icon, so both kinds look equally large. */
internal fun monoIcon(name: String, mirrored: Boolean = false, build: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder("Mono.$name", 24.dp, 24.dp, 20f, 20f, autoMirror = mirrored).addGroup(translationX = 2f, translationY = 2f).apply(build).clearGroup().build()

internal fun ImageVector.Builder.shape(path: String, evenOdd: Boolean = false, alpha: Float = 1f) {
    addPath(addPathNodes(path), if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero, fill = SolidColor(Color.Black), fillAlpha = alpha)
}
`)
console.log(failed.length ? `Left as Material icons:\n${failed.join('\n')}` : 'All converted')
