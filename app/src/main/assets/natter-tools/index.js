// Small models know tools from other apps and mix up the names of the inputs. This puts a call into the shape the runtime expects.
const names = {
  path: ["filepath", "file", "filename", "absolutepath", "targetfile"],
  content: ["contents", "text", "filetext", "code", "body"],
  oldString: ["oldtext", "oldstr", "old", "search", "find"],
  newString: ["newtext", "newstr", "new", "replace", "replacement"],
  command: ["cmd", "script", "bash", "code"],
  pattern: ["query", "regex", "search", "glob"],
  query: ["q", "search", "searchterm"],
  url: ["uri", "link", "href"],
  patchText: ["patch", "diff", "input"],
  id: ["name", "skill"],
  prompt: ["task", "instructions"],
}
const needs = {
  write: ["path", "content"], read: ["path"], edit: ["path", "oldString", "newString"], patch: ["patchText"], shell: ["command"], glob: ["pattern"],
  grep: ["pattern"], webfetch: ["url"], websearch: ["query"], skill: ["id"], subagent: ["prompt"],
}
const plain = (key) => key.toLowerCase().replace(/[^a-z]/g, "")
const parsed = (value) => {
  if (typeof value !== "string" || !/^\s*[[{]/.test(value)) return value
  try { return JSON.parse(value) } catch { return value }
}

function question(input) {
  const list = parsed(input.questions ?? input)
  return {
    questions: (Array.isArray(list) ? list : [list]).map((item) => {
      if (typeof item === "string") item = { question: item }
      const options = parsed(item.options ?? item.choices ?? input.options ?? [])
      const text = String(item.question ?? item.text ?? item.title ?? "")
      return {
        ...item,
        question: text,
        header: String(item.header ?? text).slice(0, 30),
        options: (Array.isArray(options) ? options : [options]).map((option) => {
          if (typeof option !== "object" || option === null) return { label: String(option), description: "" }
          return { ...option, label: String(option.label ?? option.value ?? option.title ?? option.name ?? ""), description: String(option.description ?? "") }
        }),
      }
    }),
  }
}

export function repair(tool, given) {
  const input = parsed(given)
  if (typeof input !== "object" || input === null || Array.isArray(input)) return tool === "question" ? question({ questions: input }) : given
  if (tool === "question") return question(input)
  const fixed = { ...input }
  for (const key of needs[tool] ?? []) {
    if (fixed[key] !== undefined) continue
    const other = Object.keys(fixed).find((name) => plain(name) === plain(key)) ?? names[key].flatMap((alias) => Object.keys(fixed).filter((name) => plain(name) === alias && !needs[tool].includes(name)))[0]
    if (other === undefined) continue
    fixed[key] = fixed[other]
    delete fixed[other]
  }
  if (tool === "webfetch") fixed.format ??= "markdown"
  if (tool === "write" && typeof fixed.content === "object" && fixed.content !== null) fixed.content = JSON.stringify(fixed.content, null, 2)
  return fixed
}

export default {
  id: "natter.tools",
  setup(context) {
    context.tool.hook("execute.before", (call) => { call.input = repair(call.tool, call.input) })
  },
}
