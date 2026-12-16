# Natter Android design system

This is the implementation guide for the Android app. Apply its tokens and interaction rules to chat, the left drawer, composer, model picker, sheets, dialogs, and future workspace screens.

## Direction

Natter is a quiet, local-first chat tool. Keep the conversation as the visual focus; keep navigation and provider controls available without persistent banners. Use a restrained blue accent, monochrome surfaces, thin borders, and concise labels. Do not copy another product's wordmark, illustrations, or exact screen layout.

The visual research references the independent design analyses in [VoltAgent's awesome-design-md collection](https://github.com/voltagent/awesome-design-md), especially its [xAI](https://getdesign.md/x.ai/design-md), [OpenAI](https://getdesign.md/openai/design-md), and [OpenCode](https://getdesign.md/opencode.ai/design-md) entries. Natter adapts their monochrome hierarchy, restrained surface treatment, and developer-friendly clarity for a native Android chat app.

## Themes

- **Default:** the existing X-inspired look, renamed. It follows Android's system light/dark setting. Use the black or white canvas, X blue accent, quiet secondary text, and thin hairline borders.
- **Light:** a simple light palette with a soft neutral page background, white content surfaces, dark readable text, and the same blue accent.
- **Dark:** a simple dark neutral palette, readable light text, subtle surface separation, and the same blue accent.

Theme selection changes only the palette. Keep component behavior, spacing, shapes, and typography consistent across modes. Treat the old `Natter` and `X` stored theme values as migration inputs; present users only with **Default**, **Light**, and **Dark**.

## Tokens

### Color roles

Use `MaterialTheme.colorScheme` rather than literal colors in components.

| Role | Default | Light | Dark |
|---|---|---|---|
| Primary | X blue `#1D9BF0` | X blue `#1D9BF0` | X blue `#1D9BF0` |
| Canvas | black or white, follows system | soft neutral `#F7F7F8` | near-black `#101113` |
| Surface | black or white, follows system | white | charcoal `#191A1D` |
| Raised surface | muted neutral, follows system | `#ECEDEF` | `#26282C` |
| Main text | high-contrast near-white or near-black | `#1B1C1F` | `#E9E9EB` |
| Secondary text | muted blue-gray | `#62646A` | `#A9AAAF` |
| Divider | low-contrast hairline | low-contrast gray | low-contrast graphite |

Use the semantic error and warning roles only for errors and warnings. Do not use warning yellow for an ordinary disconnected state.

### Type

Use the Android system sans-serif and Material 3 type roles. Keep message text comfortable to read and respect Android font scaling.

- Screen and sheet titles: `titleLarge`, semibold or bold.
- Section labels: `titleMedium` or `labelLarge`, semibold.
- Chat and settings body: `bodyMedium` or `bodyLarge`.
- Metadata and helper copy: `bodySmall` or `labelSmall`, secondary text color.
- Long model names and chat titles: one line with ellipsis where they share a row with controls.

## Layout and components

- Use a 4 dp spacing rhythm: 4, 8, 12, 16, 20, and 24 dp.
- Keep the chat canvas spacious and let the composer and messages take priority over chrome.
- Keep only the outlined menu and options circles floating at the top of chat. Do not show a persistent provider connection banner there.
- The left drawer opens from the menu button and the standard left-edge swipe. Its order is: brand and close, New chat, Incognito chat, Chats heading and count, search, recent conversation list, model-source status, then Theme and Memory shortcuts.
- Keep the drawer background flat. Use a subtle selected-chat fill and a thin accent outline; do not give every conversation a heavy card.
- Search conversations locally by title or model. Keep the empty, no-results, and populated states visually consistent.
- Use a single filled primary action for the highest-priority action in a surface. Use outlined or quiet controls for secondary actions.
- Keep controls at least 40 dp high, use clear icon descriptions, and maintain visible focus/selection states.
- Keep model/source status in the drawer and model-source controls. State labels must not imply that the app only supports Ollama.
- Style the plus-button attachment picker as a rounded floating panel with large circular icon tiles and the short actions **Camera**, **Photos**, and **File**.
- Style the top-right chat menu as a wider rounded panel with the current chat title as its header, generous icon rows, and destructive actions clearly separated and colored.
- Render **Jump to latest** as a small circular down-arrow button with the accessibility label “Jump to latest”; do not show a text pill.
- Keep the composer unified: attachments belong inside its outline, model selection and context controls stay secondary to the input, and the send/stop action remains visually balanced with the composer.
- Use the same surface, border, shape, and spacing roles in menus, bottom sheets, dialogs, model selection, and context details.

## Shape and borders

- Prefer compact rounded rectangles for cards and inputs; cap component corner radii at 16 dp.
- Use circles only for icon-only actions and compact progress indicators.
- Use a 1 dp outline for the composer, floating controls, search, and selected or interactive panels.
- Use hairline dividers to separate groups; avoid nested borders around every row.
- Avoid large shadows and decorative gradients. Reserve elevation for elements that must float above scrolling content.

## Motion and interaction

- Keep transitions short (120–180 ms) and use fades or small translations to communicate state changes.
- Avoid movement that changes the chat reading position unexpectedly.
- While generating, follow the latest message only until the user touches or scrolls the transcript. Keep the jump button available when they leave the latest position.
- Preserve keyboard and system inset behavior; the composer must remain visible above the keyboard without large jumps.
- Keep appearance and chat-history preferences on-device.

## Avoid

- Persistent provider-specific banners in the chat header.
- Large label pills for icon-only actions.
- Bright status colors for neutral states.
- Heavy card treatment on every drawer row.
- Custom colors that bypass semantic theme roles.
- Copying a referenced brand's logo or full branded composition.
