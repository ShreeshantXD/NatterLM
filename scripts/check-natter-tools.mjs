// Run with: node scripts/check-natter-tools.mjs
import assert from "node:assert/strict"
import { repair } from "../app/src/main/assets/natter-tools/index.js"

assert.deepEqual(repair("write", { file_path: "a.txt", contents: "hi" }), { path: "a.txt", content: "hi" })
assert.deepEqual(repair("write", { path: "a.json", content: { a: 1 } }), { path: "a.json", content: '{\n  "a": 1\n}' })
assert.deepEqual(repair("edit", { filePath: "a", old_string: "x", new_string: "" }), { path: "a", oldString: "x", newString: "" })
assert.deepEqual(repair("grep", { query: "x", path: "src" }), { pattern: "x", path: "src" })
assert.deepEqual(repair("shell", '{"cmd":"ls"}'), { command: "ls" })
assert.deepEqual(repair("shell", { command: "ls", script: "x" }), { command: "ls", script: "x" })
assert.deepEqual(repair("webfetch", { link: "https://a.b" }), { url: "https://a.b", format: "markdown" })
assert.deepEqual(repair("other", { file: "x" }), { file: "x" })
const asked = { questions: [{ question: "Red or blue?", header: "Colour", options: [{ label: "Red", description: "r" }, { label: "Blue", description: "" }] }] }
assert.deepEqual(repair("question", { question: "Red or blue?", header: "Colour", options: '[{"label":"Red","description":"r"},"Blue"]' }).questions[0].options, asked.questions[0].options)
assert.deepEqual(repair("question", asked), asked)
console.log("ok")
