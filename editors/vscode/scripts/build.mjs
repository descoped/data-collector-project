// Builds the extension: lays it out in out/ as it is packaged and packages it as dc-language-<version>.vsix.
// The grammars are not kept here: they are copied from the files the site and the tests of the language hold,
// docs/language/dc.tmLanguage.json and the injection grammar of every plug-in of the repository that has words
// (plugins/*/docs/*.tmLanguage.json, found by name, so a new plug-in joins without a change here), and each plug-in's
// grammar is added to the grammars the extension contributes. The build fails when a grammar has no scopeName, an
// injection grammar no injectionSelector, two grammars the same scopeName, or a path the extension contributes names
// no file. With --no-package it lays out out/ and checks it, and packages nothing (the test reads out/).
import { execFileSync } from 'node:child_process'
import { copyFileSync, existsSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join, relative } from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = join(dirname(fileURLToPath(import.meta.url)), '..')
const ROOT = join(HERE, '..', '..')
const OUT = join(HERE, 'out')
const REPOSITORY = 'https://github.com/descoped/data-collector-project'

const fail = (message) => {
  console.error(`build: ${message}`)
  process.exit(1)
}
const readJson = (file) => {
  try {
    return JSON.parse(readFileSync(file, 'utf8'))
  } catch (e) {
    return fail(`${relative(ROOT, file)} is not JSON: ${e.message}`)
  }
}

// The grammars: the language's own, the plug-ins' injections and the one that colours a Markdown code block
const language = join(ROOT, 'docs', 'language', 'dc.tmLanguage.json')
const plugins = readdirSync(join(ROOT, 'plugins'), { withFileTypes: true })
  .filter((entry) => entry.isDirectory() && existsSync(join(ROOT, 'plugins', entry.name, 'docs')))
  .flatMap((entry) => readdirSync(join(ROOT, 'plugins', entry.name, 'docs'))
    .filter((name) => name.endsWith('.tmLanguage.json'))
    .map((name) => join(ROOT, 'plugins', entry.name, 'docs', name)))
  .sort()
const markdown = join(HERE, 'markdown', 'dc-codeblock.tmLanguage.json')
if (plugins.length === 0) fail('no grammar found in plugins/*/docs/')

const manifest = readJson(join(HERE, 'package.json'))
const scopes = new Map()
const take = (file) => {
  const grammar = readJson(file)
  if (typeof grammar.scopeName !== 'string' || grammar.scopeName === '') fail(`${relative(ROOT, file)} has no scopeName`)
  if (scopes.has(grammar.scopeName)) {
    fail(`${relative(ROOT, file)} and ${relative(ROOT, scopes.get(grammar.scopeName))} have the same scopeName ${grammar.scopeName}`)
  }
  scopes.set(grammar.scopeName, file)
  return grammar
}
if (take(language).scopeName !== 'source.dc') fail('docs/language/dc.tmLanguage.json is not source.dc')
take(markdown)

rmSync(OUT, { recursive: true, force: true })
mkdirSync(join(OUT, 'syntaxes'), { recursive: true })
copyFileSync(language, join(OUT, 'syntaxes', 'dc.tmLanguage.json'))
copyFileSync(markdown, join(OUT, 'syntaxes', 'dc-codeblock.tmLanguage.json'))

const grammars = [...manifest.contributes.grammars]
for (const file of plugins) {
  const grammar = take(file)
  if (typeof grammar.injectionSelector !== 'string' || !grammar.injectionSelector.includes('source.dc')) {
    fail(`${relative(ROOT, file)} has no injectionSelector into source.dc`)
  }
  const name = file.slice(file.lastIndexOf('/') + 1)
  if (existsSync(join(OUT, 'syntaxes', name))) fail(`two grammars of the plug-ins are named ${name}`)
  copyFileSync(file, join(OUT, 'syntaxes', name))
  // Into a specification, and into a Markdown code block named dc, whose content is source.dc too
  grammars.push({ scopeName: grammar.scopeName, path: `./syntaxes/${name}`, injectTo: ['source.dc', 'text.html.markdown'] })
}

// The manifest as packaged: what the extension contributes, without what only builds it
const { scripts, devDependencies, packageManager, ...packaged } = manifest
packaged.contributes = { ...manifest.contributes, grammars }
packaged.files = ['language-configuration.json', 'syntaxes/', 'README.md', 'LICENSE']
writeFileSync(join(OUT, 'package.json'), `${JSON.stringify(packaged, null, 2)}\n`)
copyFileSync(join(HERE, 'language-configuration.json'), join(OUT, 'language-configuration.json'))
copyFileSync(join(HERE, 'README.md'), join(OUT, 'README.md'))
copyFileSync(join(ROOT, 'LICENSE'), join(OUT, 'LICENSE'))

// Every path the extension contributes names a file of out/
const paths = [
  ...packaged.contributes.languages.map((entry) => entry.configuration),
  ...packaged.contributes.grammars.map((entry) => entry.path),
]
for (const path of paths) {
  if (!path || !existsSync(join(OUT, path))) fail(`package.json contributes ${path}, which is not in the extension`)
}
for (const entry of packaged.contributes.grammars) {
  const grammar = readJson(join(OUT, entry.path))
  if (grammar.scopeName !== entry.scopeName) fail(`${entry.path} is ${grammar.scopeName}, not ${entry.scopeName}`)
}
console.log(`build: ${packaged.contributes.grammars.length} grammars in out/: ${[...scopes.keys()].join(', ')}`)

if (!process.argv.includes('--no-package')) {
  const vsix = join(HERE, `${packaged.name}-${packaged.version}.vsix`)
  const vsce = join(HERE, 'node_modules', '@vscode', 'vsce', 'vsce')
  // No dependencies: the extension has none, and out/ has no node_modules. The links of the README lead to the
  // repository, where it stands in editors/vscode.
  execFileSync(process.execPath, [vsce, 'package', '--no-dependencies', '--out', vsix,
    '--baseContentUrl', `${REPOSITORY}/blob/master/editors/vscode`,
    '--baseImagesUrl', `${REPOSITORY}/raw/master/editors/vscode`], { cwd: OUT, stdio: 'inherit' })
  console.log(`build: ${relative(HERE, vsix)}`)
}
