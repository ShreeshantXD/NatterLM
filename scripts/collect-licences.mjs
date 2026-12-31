// Collects the licence texts of everything inside the APK into app/src/main/assets/licences.
// Run it again, and check the versions below, whenever the runtime or a library changes: node scripts/collect-licences.mjs
import { mkdirSync, writeFileSync } from "node:fs"
import { gunzipSync, inflateRawSync } from "node:zlib"

const OUT = new URL("../app/src/main/assets/licences/", import.meta.url)
const OPENCODE = "v2.3.2"
const RIPGREP = "15.1.0"
const BUN = "bun-v1.4.2"
const LITERT_LM = "0.21.0"
const LITERT = "2.5.0"
const LLAMA = "b13865"
const LICENCE = /^(un)?licen[cs]e|^copying|^notice|^copyright/i

async function get(url) {
  for (let attempt = 1; ; attempt++) {
    try {
      const response = await fetch(url, { signal: AbortSignal.timeout(60_000) })
      if (response.ok) return Buffer.from(await response.arrayBuffer())
      if (response.status === 404) throw Object.assign(new Error(`404 ${url}`), { final: true })
      throw new Error(`${response.status} ${url}`)
    } catch (error) {
      if (error.final || attempt === 4) throw error
      await new Promise((done) => setTimeout(done, attempt * 1500))
    }
  }
}
const text = async (url) => (await get(url)).toString("utf8").replace(/\r/g, "").trim()
const github = (repo, ref, path) => text(`https://raw.githubusercontent.com/${repo}/${ref}/${path}`)

/** The licence files at the top of a .tar.gz package, and its package.json. */
async function readPackage(url) {
  const tar = gunzipSync(await get(url))
  const found = { texts: [], manifest: {} }
  for (let at = 0; at + 512 <= tar.length && tar[at]; ) {
    const field = (from, length) => tar.toString("utf8", at + from, at + from + length).replace(/\0.*$/s, "")
    const size = parseInt(field(124, 12).trim() || "0", 8)
    const path = field(0, 100).split("/")
    const body = () => tar.toString("utf8", at + 512, at + 512 + size).replace(/\r/g, "").trim()
    if (path.length === 2 && ["0", ""].includes(field(156, 1))) {
      if (path[1] === "package.json") found.manifest = JSON.parse(body())
      else if (LICENCE.test(path[1]) && size) found.texts.push(body())
    }
    at += 512 + Math.ceil(size / 512) * 512
  }
  return found
}

/** One text file from an Android library (.aar, a zip file) on Google's Maven server. */
async function fromLibrary(path, version, name) {
  const zip = await get(`https://dl.google.com/dl/android/maven2/com/google/ai/edge/${path}/${version}/${path.split("/").pop()}-${version}.aar`)
  let at = zip.readUInt32LE(zip.lastIndexOf("PK\x05\x06", undefined, "latin1") + 16)
  while (zip.readUInt32LE(at) === 0x02014b50) {
    const [names, extra, comment] = [28, 30, 32].map((field) => zip.readUInt16LE(at + field))
    if (zip.toString("utf8", at + 46, at + 46 + names) === name) {
      const local = zip.readUInt32LE(at + 42)
      const start = local + 30 + zip.readUInt16LE(local + 26) + zip.readUInt16LE(local + 28)
      const body = zip.subarray(start, start + zip.readUInt32LE(at + 20))
      return (zip.readUInt16LE(at + 10) ? inflateRawSync(body) : body).toString("utf8").replace(/\r/g, "").trim()
    }
    at += 46 + names + extra + comment
  }
  throw new Error(`${name} is not in ${path} ${version}`)
}

/** Every package the OpenCode command line can load, from its lock file. More than the bundle holds, never less. */
async function npmPackages() {
  const lock = JSON.parse((await github("anomalyco/opencode", OPENCODE, "bun.lock")).replace(/,(\s*[}\]])/g, "$1"))
  const workspaces = Object.fromEntries(Object.values(lock.workspaces).map((entry) => [entry.name, entry]))
  const names = (entry) => Object.keys({ ...entry.dependencies, ...entry.optionalDependencies })
  const queue = [["@opencode/cli", []]]
  const seen = new Set()
  const found = new Set()
  while (queue.length) {
    const [name, path] = queue.pop()
    if (workspaces[name]) {
      if (!seen.has(name)) names(workspaces[name]).forEach((next) => queue.push([next, [name]]))
      seen.add(name)
      continue
    }
    let key
    for (let depth = path.length; depth >= 0 && !key; depth--) {
      const candidate = [...path.slice(0, depth), name].join("/")
      if (lock.packages[candidate]) key = candidate
    }
    if (!key || seen.has(key)) continue
    seen.add(key)
    const entry = lock.packages[key]
    if (!/[-/](darwin|win32|windows|freebsd|x64|ia32|musl)\b/.test(entry[0])) found.add(entry[0])
    names(entry.find((part) => part && typeof part === "object" && !Array.isArray(part)) ?? {}).forEach((next) => queue.push([next, [...(key === name ? [] : path), name]]))
  }
  return [...found].sort()
}

const LINE = "\n\n" + "-".repeat(60) + "\n\n"
const join = (parts) => parts.join(LINE) + "\n"

/** Puts packages that share the same text under one copy of it. */
async function packages(ids, urlOf) {
  const groups = new Map()
  const missing = []
  const queue = [...ids]
  await Promise.all(Array.from({ length: 16 }, async () => {
    for (let id; (id = queue.shift()); ) {
      const { texts, manifest } = await readPackage(urlOf(id))
      if (!texts.length) missing.push(`${id}: ${manifest.license?.type ?? manifest.license ?? "see its repository"}`)
      for (const body of texts) groups.set(body, [...(groups.get(body) ?? []), id])
    }
  }))
  const parts = [...groups].map(([body, users]) => `${users.sort().join("\n")}\n\n${body}`).sort()
  if (missing.length) parts.push(`These packages name a licence but contain no text of it:\n\n${missing.sort().join("\n")}`)
  return parts
}

const npm = await npmPackages()
const crates = [...(await github("BurntSushi/ripgrep", RIPGREP, "Cargo.lock")).matchAll(/name = "(.+)"\nversion = "(.+)"\nsource/g)].map((match) => `${match[1]}@${match[2]}`)
const titled = (list) => Promise.all(list.map(async ([title, ...from]) => `${title}\n\n${await (from.length === 1 ? text(from[0]) : github(...from))}`))

const LGPL21 = ["git/git", "v2.55.0", "LGPL-2.1"]
const files = {
  "opencode.txt": titled([
    ["OpenCode 2.3.2", "anomalyco/opencode", OPENCODE, "LICENSE"],
    ["opencode-termux: the Android build of OpenCode, and libopencode-crhandler", "Hope2333/opencode-termux", "native-android", "LICENSE"],
    ["opencode-android: the build of ripgrep and the packaging of Git and Bun", "hi77x/opencode-android", "HEAD", "LICENSE"],
  ]).then((parts) => ["OpenCode's name is used only to say which program this is. The OpenCode project did not make, review or endorse NatterLM.", ...parts]),
  "opencode-packages.txt": packages(npm, (id) => {
    const at = id.lastIndexOf("@")
    return `https://registry.npmjs.org/${id.slice(0, at)}/-/${id.slice(0, at).split("/").pop()}-${id.slice(at + 1)}.tgz`
  }),
  "ripgrep.txt": Promise.all([
    titled([["ripgrep 15.1.0 (MIT or Unlicense)", "BurntSushi/ripgrep", RIPGREP, "LICENSE-MIT"], ["ripgrep 15.1.0", "BurntSushi/ripgrep", RIPGREP, "UNLICENSE"]]),
    packages(crates, (id) => `https://static.crates.io/crates/${id.split("@")[0]}/${id.replace("@", "-")}.crate`),
  ]).then((parts) => parts.flat()),
  "bun.txt": titled([
    ["Bun 1.4.2, and Bun 1.4.0 inside the OpenCode program", "oven-sh/bun", BUN, "LICENSE.md"],
    ["GNU Library General Public License 2 (JavaScriptCore and WebKit)", "oven-sh/WebKit", "0f966e81b78c84bb23213e391bc679c4ef83e56b", "Source/JavaScriptCore/COPYING.LIB"],
    ["GNU Lesser General Public License 2.1 (TinyCC)", ...LGPL21],
    ["BoringSSL", "google/boringssl", "HEAD", "LICENSE"],
    ["Brotli", "google/brotli", "HEAD", "LICENSE"],
    ["libarchive", "libarchive/libarchive", "HEAD", "COPYING"],
    ["lol-html", "cloudflare/lol-html", "HEAD", "LICENSE"],
    ["ls-hpack", "litespeedtech/ls-hpack", "HEAD", "LICENSE"],
    ["ls-qpack", "litespeedtech/ls-qpack", "HEAD", "LICENSE"],
    ["lsquic", "litespeedtech/lsquic", "HEAD", "LICENSE"],
    ["lsquic, parts from Chromium", "litespeedtech/lsquic", "HEAD", "LICENSE.chrome"],
    ["mimalloc", "microsoft/mimalloc", "HEAD", "LICENSE"],
    ["Zstandard", "facebook/zstd", "HEAD", "LICENSE"],
    ["simdutf", "simdutf/simdutf", "HEAD", "LICENSE-MIT"],
    ["zlib-ng", "zlib-ng/zlib-ng", "HEAD", "LICENSE.md"],
    ["c-ares", "c-ares/c-ares", "HEAD", "LICENSE.md"],
    ["ICU", "unicode-org/icu", "HEAD", "LICENSE"],
    ["base64", "aklomp/base64", "HEAD", "LICENSE"],
    ["libdeflate", "ebiggers/libdeflate", "HEAD", "COPYING"],
    ["libjpeg-turbo", "libjpeg-turbo/libjpeg-turbo", "HEAD", "LICENSE.md"],
    ["libspng", "randy408/libspng", "HEAD", "LICENSE"],
    ["libwebp", "webmproject/libwebp", "HEAD", "COPYING"],
    ["Highway", "google/highway", "HEAD", "LICENSE"],
    ["uucode", "jacobsandlund/uucode", "HEAD", "LICENSE.md"],
    ["uWebSockets and uSockets", "oven-sh/bun", BUN, "packages/bun-uws/LICENSE"],
  ]),
  "git.txt": titled([
    ["Git 2.55.0. The licence below covers Git, not the rest of the app: Git is a separate program that NatterCode starts.", "git/git", "v2.55.0", "COPYING"],
    ["Parts of Git", ...LGPL21],
  ]),
  "git-libraries.txt": titled([
    ["curl 8.22.0", "curl/curl", "curl-8_22_0", "COPYING"],
    ["OpenSSL 3.6.3", "openssl/openssl", "openssl-3.6.3", "LICENSE.txt"],
    ["Expat 2.8.4", "libexpat/libexpat", "R_2_8_4", "COPYING"],
    ["PCRE2 10.47", "PCRE2Project/pcre2", "pcre2-10.47", "LICENCE.md"],
    ["libssh2 1.11.1", "libssh2/libssh2", "libssh2-1.11.1", "COPYING"],
    ["zlib 1.3.2", "madler/zlib", "v1.3.2", "LICENSE"],
    ["nghttp2 1.70.0", "nghttp2/nghttp2", "v1.70.0", "COPYING"],
    ["nghttp3 1.18.0", "ngtcp2/nghttp3", "v1.18.0", "COPYING"],
    ["ngtcp2 1.25.0", "ngtcp2/ngtcp2", "v1.25.0", "COPYING"],
    ["Mozilla's list of certificate authorities, under the Mozilla Public License 2.0", "https://www.mozilla.org/media/MPL/2.0/index.txt"],
    ["libiconv and libcharset 1.19, under the GNU Lesser General Public License 2.1", ...LGPL21],
  ]),
  "litert.txt": Promise.all([
    fromLibrary("litertlm/litertlm-android", LITERT_LM, "LICENSE").then((body) => `LiteRT-LM ${LITERT_LM} and LiteRT ${LITERT}\n\n${body}`),
    fromLibrary("litertlm/litertlm-android", LITERT_LM, "THIRD_PARTY_NOTICE.txt").then((body) => `Parts of LiteRT-LM\n\n${body}`),
    fromLibrary("litert/litert-ynnpack", LITERT, "THIRD_PARTY_NOTICE.txt").then((body) => `Parts of LiteRT\n\n${body}`),
  ]),
  "llama.txt": titled([
    [`llama.cpp ${LLAMA}, with ggml`, "ggml-org/llama.cpp", LLAMA, "LICENSE"],
    ["JSON for Modern C++", "ggml-org/llama.cpp", LLAMA, "licenses/LICENSE-jsonhpp"],
    ["cpp-httplib", "ggml-org/llama.cpp", LLAMA, "vendor/cpp-httplib/LICENSE"],
    ["Wuffs", "ggml-org/llama.cpp", LLAMA, "vendor/wuffs/LICENSE"],
    ["xxHash", "ggml-org/llama.cpp", LLAMA, "vendor/hash/xxhash/LICENSE"],
    ["miniaudio", "mackron/miniaudio", "HEAD", "LICENSE"],
    ["subprocess.h", "sheredom/subprocess.h", "HEAD", "LICENSE"],
    ["BoringSSL", "google/boringssl", "HEAD", "LICENSE"],
  ]),
  "mono-icons.txt": titled([
    ["Mono icon theme by Witali Hirsch, at commit 5c69fc5, with icons from Adwaita by the GNOME Project. Changed: converted to Compose vectors by scripts/convert-mono-icons.mjs in the app's source. Source: https://github.com/witalihirsch/Mono-icon-theme and https://github.com/ShreeshantXD/NatterLM", "witalihirsch/Mono-icon-theme", "5c69fc5fd45721208168751a47778949e4a9362e", "license"],
  ]),
  "android.txt": titled([
    ["AndroidX, Jetpack Compose, Material Icons, Kotlin, kotlinx.coroutines, kotlinx.serialization, OkHttp, Okio, PdfBox-Android, Gson, Guava ListenableFuture, JSpecify and JetBrains annotations", "https://www.apache.org/licenses/LICENSE-2.0.txt"],
    ["PdfBox, which PdfBox-Android is made from", "apache/pdfbox", "2.0.27", "NOTICE.txt"],
    ["PdfBox, licences of its parts", "apache/pdfbox", "2.0.27", "LICENSE.txt"],
    ["jsoup 1.20.1", "jhy/jsoup", "jsoup-1.20.1", "LICENSE"],
    ["Jakarta Mail and Jakarta Activation 1.6.8 for Android, used under the Eclipse Public License 2.0. Unchanged; source code: https://github.com/eclipse-ee4j/mail", "eclipse-ee4j/mail", "1.6.8", "LICENSE.md"],
    ["Bouncy Castle 1.72", "bcgit/bc-java", "r1rv72", "LICENSE.html"],
  ]).then((parts) => parts.map((part) => part.replace(/<\/?(html|body|p|br)\b[^>]*>\n?/gi, ""))),
}

mkdirSync(OUT, { recursive: true })
const results = await Promise.allSettled(Object.entries(files).map(async ([name, parts]) => {
  const body = join(await parts)
  writeFileSync(new URL(name, OUT), body)
  console.log(name, body.length)
}))
const failed = results.filter((result) => result.status === "rejected")
failed.forEach((result) => console.error(String(result.reason)))
process.exit(failed.length ? 1 : 0)
