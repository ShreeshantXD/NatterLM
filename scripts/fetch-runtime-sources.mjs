// Collects the source code we must offer with every APK that contains the NatterCode runtime (Git is GPL-2.0, libiconv,
// JavaScriptCore and TinyCC are LGPL). Attach everything in outputs/runtime-sources to the same release as the APK.
// Usage: node scripts/fetch-runtime-sources.mjs
import { execFileSync } from "node:child_process"
import { createHash } from "node:crypto"
import { existsSync, mkdirSync, readFileSync, readdirSync, renameSync, rmSync, writeFileSync } from "node:fs"
import { join } from "node:path"
import { fileURLToPath } from "node:url"

const OUT = fileURLToPath(new URL("../outputs/runtime-sources/", import.meta.url))
const archive = (repo, ref) => `https://codeload.github.com/${repo}/tar.gz/${ref}`
const SOURCES = [
  // The two hashes are the ones Termux checked when it built these versions.
  ["git-2.55.0.tar.xz", "https://mirrors.kernel.org/pub/software/scm/git/git-2.55.0.tar.xz", "457fdb04dc8728e007d4688695e6912e6f680727920f2a40bf11eacc17505357"],
  ["libiconv-1.19.tar.gz", "https://mirrors.kernel.org/gnu/libiconv/libiconv-1.19.tar.gz", "88dd96a8c0464eca144fc791ae60cd31cd8ee78321e67397e25fc095c4a19aa6"],
  // The build scripts and patches, at the commits that set these versions.
  ["termux-packages-git-2.55.0.tar.gz", archive("termux/termux-packages", "956ce7cc5af327846c0e282b898cac276479c8a5")],
  ["termux-packages-libiconv-1.19.tar.gz", archive("termux/termux-packages", "c29c8a07c1982c640cfed0fda5cf8df95a0a6ec8")],
  ["bun-1.4.0.tar.gz", archive("oven-sh/bun", "refs/tags/bun-v1.4.0")],
  ["bun-1.4.2.tar.gz", archive("oven-sh/bun", "refs/tags/bun-v1.4.2")],
  ["tinycc.tar.gz", archive("oven-sh/tinycc", "05f0fafaa3be31e31d7b4b5c17dc60f62c991171")],
]
const WEBKIT = { "bun-1.4.0": "0f966e81b78c84bb23213e391bc679c4ef83e56b", "bun-1.4.2": "2e2aa2290fac856d6f451ceacb58f7f5b44dd057" }
// GitHub refuses to pack all of WebKit, and Bun uses only these folders of it.
const WEBKIT_FOLDERS = ["Source/JavaScriptCore", "Source/WTF", "Source/bmalloc", "Source/cmake"]

const sha256 = (file) => createHash("sha256").update(readFileSync(file)).digest("hex")
mkdirSync(OUT, { recursive: true })

await Promise.all(SOURCES.map(async ([name, url, expected]) => {
  const file = join(OUT, name)
  if (!existsSync(file)) {
    const response = await fetch(url)
    if (!response.ok) throw new Error(`${response.status} ${url}`)
    writeFileSync(file, Buffer.from(await response.arrayBuffer()))
  }
  if (expected && sha256(file) !== expected) {
    rmSync(file)
    throw new Error(`Wrong SHA-256 for ${name}`)
  }
  console.log(name)
}))

for (const [bun, commit] of Object.entries(WEBKIT)) {
  const name = `webkit-for-${bun}.tar.gz`
  if (existsSync(join(OUT, name))) continue
  const folder = join(OUT, "webkit-checkout")
  rmSync(folder, { recursive: true, force: true })
  mkdirSync(folder)
  const git = (...args) => execFileSync("git", ["-c", "core.longpaths=true", "-c", "core.autocrlf=false", "-C", folder, ...args], { stdio: ["ignore", "ignore", "inherit"] })
  git("init", "-q")
  git("remote", "add", "origin", "https://github.com/oven-sh/WebKit.git")
  git("sparse-checkout", "set", ...WEBKIT_FOLDERS)
  git("fetch", "-q", "--depth=1", "--filter=blob:none", "origin", commit)
  git("checkout", "-q", "FETCH_HEAD")
  execFileSync("tar", ["--exclude=.git", "-czf", "webkit.part", "webkit-checkout"], { cwd: OUT })
  renameSync(join(OUT, "webkit.part"), join(OUT, name)) // Only a finished archive gets its name.
  rmSync(folder, { recursive: true, force: true })
  console.log(name)
}

const names = readdirSync(OUT).filter((name) => /\.tar\.(gz|xz)$/.test(name)).sort()
writeFileSync(join(OUT, "SHA256SUMS"), names.map((name) => `${sha256(join(OUT, name))}  ${name}\n`).join(""))
