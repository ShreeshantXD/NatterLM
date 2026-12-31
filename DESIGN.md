# Natter Android design system

This is the implementation guide for the Android app. Apply its tokens and interaction rules to chat, the side menu, composer, model picker, sheets, dialogs, and future workspace screens.

## Direction

Natter is a quiet, local-first chat tool. Keep the conversation as the visual focus; keep navigation and provider controls available without persistent banners. Use a restrained blue accent, monochrome surfaces, thin borders, and concise labels. Do not copy another product's wordmark, illustrations, or exact screen layout.

The visual research references the independent design analyses in [VoltAgent's awesome-design-md collection](https://github.com/voltagent/awesome-design-md), especially its [xAI](https://getdesign.md/x.ai/design-md), [OpenAI](https://getdesign.md/openai/design-md), and [OpenCode](https://getdesign.md/opencode.ai/design-md) entries. Natter adapts their monochrome hierarchy, restrained surface treatment, and developer-friendly clarity for a native Android chat app.

## Themes

- **Default:** the existing X-inspired look, renamed. It follows Android's system light/dark setting. Use the black or white canvas, X blue accent, quiet secondary text, and thin hairline borders.
- **Light:** a simple light palette with a white page, soft blue-gray panels, dark readable text, and a darker blue accent that stays readable on white.
- **Dark:** a simple dark neutral palette, readable light text, subtle surface separation, and the same blue accent.

Theme selection changes only the palette. Keep component behavior, spacing, shapes, and typography consistent across modes. Treat the old `Natter` and `X` stored theme values as migration inputs; present users only with **Default**, **Light**, and **Dark**.

## Tokens

### Color roles

Use `MaterialTheme.colorScheme` rather than literal colors in components.

| Role | Default, dark | Dark | Light, and Default in light mode |
|---|---|---|---|
| Primary | X blue `#1D9BF0` | X blue `#1D9BF0` | `#1277C4` |
| Canvas | black | near-black `#101113` | white |
| Panel | `#0F1113` | `#191A1D` | `#F3F5F7` |
| Raised surface | `#1A1D21` | `#26282C` | `#EDF1F4` |
| Main text | `#E7E9EA` | `#E9E9EB` | `#0F1419` |
| Secondary text | `#929EAA` | `#A9AAAF` | `#536471` |
| Divider | `#2A2E33` | `#383B41` | `#E1E6EA` |

The values are set in `natterColorScheme` in `MainActivity.kt`.

Use the semantic error and warning roles only for errors and warnings. Do not use warning yellow for an ordinary disconnected state.

### Type

Use the font the user picked (Manrope by default, see `NatterType.kt`) and Material 3 type roles. Keep message text comfortable to read and respect Android font scaling.

- Screen and sheet titles: `titleLarge`, semibold or bold.
- Section labels: `titleMedium` or `labelLarge`, semibold.
- Chat and settings body: `bodyMedium` or `bodyLarge`.
- Metadata and helper copy: `bodySmall` or `labelSmall`, secondary text color.
- Long model names and chat titles: one line with ellipsis where they share a row with controls.

## Layout and components

- Use a 4 dp spacing rhythm: 4, 8, 12, 16, 20, and 24 dp.
- Keep the chat canvas spacious and let the composer and messages take priority over chrome.
- Keep only the outlined menu and options circles floating at the top of chat. Do not show a persistent provider connection banner there.
- The side menu opens from the menu button and the standard left-edge swipe, and is the same in Chat and Code. Its order is: brand and close, the Chat and Code switch, the new button with a square side button (Incognito in Chat), search, history grouped by date, then the model source with its status, and Settings.
- Keep the menu background flat. The open chat has a subtle fill; do not give every conversation a heavy card.
- Build screens from the shared pieces in `NatterPanels.kt`: `NatterPanel`, `PanelGroup`, `PanelRow`, `PanelSwitchRow`, `PanelButton`, `PanelNote` and `NatterDialog`, with `NatterMenu` from `MainActivity.kt` for pop-ups. A new screen should not need its own row or button.
- Search conversations locally by title or model. Keep the empty, no-results, and populated states visually consistent.
- Use a single filled primary action for the highest-priority action in a surface. Use outlined or quiet controls for secondary actions.
- Keep controls at least 40 dp high, use clear icon descriptions, and maintain visible focus/selection states.
- Keep model/source status in the side menu and model-source controls. State labels must not imply that the app only supports Ollama.
- The plus button opens the shared pop-up menu, in three groups: **Camera**, **Photos** and **File**; the shortcuts for making slides, a PDF, a Word document or a spreadsheet; and **Plugins**.
- The top-right chat menu uses the same pop-up menu, with destructive actions last, separated and colored.
- Render **Jump to latest** as a small circular down-arrow in the corner above the message box, with the accessibility label “Jump to latest”; do not show a text pill. It turns blue while a reply is running. Its tap area is larger than the circle.
- Keep the composer unified: attachments belong inside its outline, model selection and context controls stay secondary to the input, and the send/stop action remains visually balanced with the composer.
- Use the same surface, border, shape, and spacing roles in menus, bottom sheets, dialogs, model selection, and context details.

## Shape and borders

- Prefer rounded rectangles with `natterShape`: 10 to 16 dp for rows, buttons and cards, up to 28 dp for the message box and large panels.
- Use circles only for icon-only actions and compact progress indicators.
- Use a 1 dp outline for the composer, floating controls, search, and selected or interactive panels.
- Use hairline dividers to separate groups; avoid nested borders around every row.
- Avoid large shadows and decorative gradients. Reserve elevation for elements that must float above scrolling content.

## Motion and interaction

- Keep transitions short (120–180 ms) and use fades or small translations to communicate state changes.
- Longer motion is only for the logo when the app opens and for replies: whole words fade in at a steady pace and the list glides (`ReplyMotion.kt`).
- Waiting is shown by a dot-matrix animation, while the model thinks and while NatterCode starts. Show one at a time, and no second indicator or status text next to it.
- Avoid movement that changes the chat reading position unexpectedly.
- While generating, follow the latest message only until the user touches or scrolls the transcript. Keep the jump button available when they leave the latest position.
- Preserve keyboard and system inset behavior; the composer must remain visible above the keyboard without large jumps.
- Keep appearance and chat-history preferences on-device.

## Avoid

- Persistent provider-specific banners in the chat header.
- Large label pills for icon-only actions.
- Bright status colors for neutral states.
- Heavy card treatment on every row of the side menu.
- Custom colors that bypass semantic theme roles.
- Copying a referenced brand's logo or full branded composition.
