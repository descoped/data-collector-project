// Colours real specifications with the grammars as the extension contributes them (out/package.json, laid out by
// `node scripts/build.mjs --no-package`), with VS Code's own TextMate engine, and checks a few of the colours: a word,
// a string, a comment, a query of a plug-in's language, and a specification in a code block of Markdown.
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, join } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'
import oniguruma from 'vscode-oniguruma'
import textmate from 'vscode-textmate'

const HERE = join(dirname(fileURLToPath(import.meta.url)), '..')
const ROOT = join(HERE, '..', '..')
const OUT = join(HERE, 'out')
const require = createRequire(import.meta.url)

const manifest = JSON.parse(readFileSync(join(OUT, 'package.json'), 'utf8'))
const grammars = manifest.contributes.grammars
const files = new Map(grammars.map((entry) => [entry.scopeName, join(OUT, entry.path)]))
const injections = new Map()
for (const entry of grammars) {
  for (const target of entry.injectTo ?? []) injections.set(target, [...(injections.get(target) ?? []), entry.scopeName])
}
// Markdown's own grammar is VS Code's; a grammar of no patterns stands in for it, so only the injection colours. With
// VS Code's real one (1.149's markdown-basics, checked by hand) the code block is coloured the same: the injection's
// `L:` comes before Markdown's own fenced blocks, and the line after the closing fence is Markdown's again.
files.set('text.html.markdown', null)

await oniguruma.loadWASM(readFileSync(require.resolve('vscode-oniguruma/release/onig.wasm')).buffer)
const registry = new textmate.Registry({
  onigLib: Promise.resolve({
    createOnigScanner: (patterns) => new oniguruma.OnigScanner(patterns),
    createOnigString: (text) => new oniguruma.OnigString(text),
  }),
  loadGrammar: async (scopeName) => {
    if (!files.has(scopeName)) return null
    const file = files.get(scopeName)
    if (file === null) return { scopeName, patterns: [] }
    return textmate.parseRawGrammar(readFileSync(file, 'utf8'), file)
  },
  getInjections: (scopeName) => injections.get(scopeName),
})

// Each token of a text with its scopes, line by line
const colour = async (scopeName, text) => {
  const grammar = await registry.loadGrammar(scopeName)
  let stack = textmate.INITIAL
  const tokens = []
  for (const line of text.split('\n')) {
    const result = grammar.tokenizeLine(line, stack)
    for (const token of result.tokens) tokens.push({ text: line.slice(token.startIndex, token.endIndex), scopes: token.scopes })
    stack = result.ruleStack
  }
  return tokens
}
// Some token of the text has the scope
const has = (tokens, text, scope) =>
  assert.ok(tokens.some((t) => t.text === text && t.scopes.includes(scope)), `no ${JSON.stringify(text)} of ${scope}`)
const spec = (path) => readFileSync(join(ROOT, path), 'utf8')

test('every grammar the extension contributes loads', async () => {
  for (const entry of grammars) assert.ok(await registry.loadGrammar(entry.scopeName), entry.scopeName)
  assert.ok(grammars.some((entry) => entry.scopeName === 'dc.injection.css'), 'the grammar of css')
})

test('a specification with css queries', async () => {
  const tokens = await colour('source.dc', spec('data-collector-core/src/test/specs/html-list-spec.dc'))
  has(tokens, 'specification', 'keyword.control.dc')
  has(tokens, 'feed', 'keyword.control.dc')
  has(tokens, 'books', 'entity.name.function.dc')
  has(tokens, 'https://books.example.test', 'string.quoted.double.dc')
  has(tokens, 'css', 'support.function.query.dc.css')
  has(tokens, 'ul.books > li.book', 'string.regexp.query.dc.css')
  has(tokens, '[0-9]{4}', 'string.regexp.query.dc')
})

test('a comment', async () => {
  const tokens = await colour('source.dc', spec('data-collector-core/src/test/specs/changed-records-spec.dc'))
  const comment = tokens.find((t) => t.text.trimStart().startsWith('//'))
  assert.ok(comment, 'no comment')
  assert.ok(comment.scopes.includes('comment.line.double-slash.dc'))
})

test('a code block of Markdown named dc or dcl', async () => {
  for (const name of ['dc', 'dcl']) {
    const tokens = await colour('text.html.markdown', [
      'A list of books:',
      '',
      `\`\`\`${name}`,
      'feed books "${page}" {',
      "  items css 'li.book' {",
      '  }',
      '}',
      '```',
      'feed is a word here',
    ].join('\n'))
    has(tokens, 'feed', 'keyword.control.dc')
    has(tokens, 'feed', 'meta.embedded.block.dc')
    has(tokens, 'li.book', 'string.regexp.query.dc.css')
    const after = tokens.find((t) => t.text.startsWith('feed is'))
    assert.ok(!after.scopes.some((scope) => scope.includes('dc')), `the code block ends: ${after.scopes}`)
  }
})
