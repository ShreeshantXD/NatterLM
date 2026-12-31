// Downloads the pinned llama.cpp server for Android and puts it where the app build picks it up: node scripts/fetch-llama-runtime.mjs
// After changing the version, update LLAMA_ARCHITECTURES in GgufFile.kt, scripts/collect-licences.mjs and THIRD_PARTY_NOTICES.md.
import { createHash } from "node:crypto"
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs"
import { fileURLToPath } from "node:url"
import { gunzipSync } from "node:zlib"

const VERSION = "b13865"
const SHA256 = "5801e01358baf84fbdc4c13a1cea8b6e30309c90005f24d5b5dc5a7ca0112fe9"
const NAME = `llama-${VERSION}-bin-android-arm64.tar.gz`
const NEEDED = /^(llama-server|libllama-server-impl\.so|libllama-common\.so|libllama\.so|libmtmd\.so|libggml\.so|libggml-base\.so|libggml-cpu-.+\.so)$/

const work = new URL("../work/llama-runtime/", import.meta.url)
const libraries = new URL("../app/src/main/jniLibs/arm64-v8a/", import.meta.url)
const hash = (data) => createHash("sha256").update(data).digest("hex")

async function download() {
  const file = new URL(NAME, work)
  if (existsSync(file) && hash(readFileSync(file)) === SHA256) return readFileSync(file)
  console.log(`Downloading ${NAME} ...`)
  const response = await fetch(`https://github.com/ggml-org/llama.cpp/releases/download/${VERSION}/${NAME}`)
  if (!response.ok) throw new Error(`HTTP ${response.status}`)
  const data = Buffer.from(await response.arrayBuffer())
  if (hash(data) !== SHA256) throw new Error(`SHA-256 of ${NAME} is ${hash(data)}, expected ${SHA256}`)
  writeFileSync(file, data)
  return data
}

/** The release carries about 270 MB of debugging data. This keeps what Android loads, like the NDK's strip tool. */
function strip(elf) {
  const at = Number(elf.readBigUInt64LE(40))
  const count = elf.readUInt16LE(60)
  const sections = Array.from({ length: count }, (_, i) => Buffer.from(elf.subarray(at + i * 64, at + i * 64 + 64)))
  const type = (section) => section.readUInt32LE(4)
  const end = (section) => Number(section.readBigUInt64LE(24)) + (type(section) === 8 ? 0 : Number(section.readBigUInt64LE(32)))
  const loaded = sections.filter((section) => section.readBigUInt64LE(8) & 2n)
  // Sections refer to each other by position, so the loaded ones have to come first, right after the empty one.
  if (sections.slice(1, loaded.length + 1).some((section, i) => section !== loaded[i])) throw new Error("Unexpected order of sections")
  const body = elf.subarray(0, Math.max(...loaded.map(end)))
  const names = sections[elf.readUInt16LE(62)]
  const nameTable = elf.subarray(Number(names.readBigUInt64LE(24)), end(names))
  const padding = Buffer.alloc((8 - ((body.length + nameTable.length) % 8)) % 8)
  names.writeBigUInt64LE(BigInt(body.length), 24)
  const out = Buffer.concat([body, nameTable, padding, sections[0], ...loaded, names])
  out.writeBigUInt64LE(BigInt(body.length + nameTable.length + padding.length), 40)
  out.writeUInt16LE(loaded.length + 2, 60)
  out.writeUInt16LE(loaded.length + 1, 62)
  return out
}

/**
 * Makes the program look for its libraries in its own folder, so it doesn't depend on LD_LIBRARY_PATH, which the
 * emulator's ARM translation drops. It takes the place of the entry for libm.so, which only the libraries use and load
 * themselves, because both texts are seven letters long.
 */
function searchOwnFolder(elf) {
  const at = Number(elf.readBigUInt64LE(40))
  const sections = Array.from({ length: elf.readUInt16LE(60) }, (_, i) => at + i * 64)
  const place = (type) => sections.filter((section) => elf.readUInt32LE(section + 4) === type).map((section) => [24, 32, 40].map((field) => (field === 40 ? elf.readUInt32LE(section + field) : Number(elf.readBigUInt64LE(section + field)))))
  const [[dynamic, length, strings]] = place(6)
  const texts = Number(elf.readBigUInt64LE(sections[strings] + 24))
  for (let entry = dynamic; entry < dynamic + length; entry += 16) {
    const text = texts + Number(elf.readBigUInt64LE(entry + 8))
    if (elf.readBigUInt64LE(entry) !== 1n || elf.toString("latin1", text, text + 8) !== "libm.so\0") continue
    // A symbol version that names this library would end up without it.
    if (place(0x6ffffffe).some(([from, size]) => elf.subarray(from, from + size).includes(elf.subarray(entry + 8, entry + 12)))) break
    elf.write("$ORIGIN", text, "latin1")
    elf.writeBigUInt64LE(29n, entry)
    return elf
  }
  throw new Error("llama-server is built differently now, look at its libraries again")
}

mkdirSync(work, { recursive: true })
mkdirSync(libraries, { recursive: true })
const tar = gunzipSync(await download())
let written = 0
for (let at = 0; at + 512 <= tar.length && tar[at]; ) {
  const field = (from, length) => tar.toString("utf8", at + from, at + from + length).replace(/\0.*$/s, "")
  const size = parseInt(field(124, 12).trim() || "0", 8)
  const name = field(0, 100).split("/").pop()
  if (NEEDED.test(name) && "0" === (field(156, 1) || "0")) {
    // Android only unpacks and lets the app start files called lib*.so.
    const program = name === "llama-server"
    const target = program ? "libllama-server.so" : name
    const stripped = strip(tar.subarray(at + 512, at + 512 + size))
    const data = program ? searchOwnFolder(stripped) : stripped
    writeFileSync(new URL(target, libraries), data)
    console.log(`${String(data.length).padStart(12)}  ${target}`)
    written++
  }
  at += 512 + Math.ceil(size / 512) * 512
}
if (written !== 14) throw new Error(`Expected 14 files, found ${written}`)
console.log(`llama.cpp ${VERSION} is ready in ${fileURLToPath(libraries)}`)
