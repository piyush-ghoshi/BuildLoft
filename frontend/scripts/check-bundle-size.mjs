// Checks compressed (gzip) bundle sizes in dist/ against bundle-budget.json and compares them with
// bundle-baseline.json. Run after `npm run build`.
//   node scripts/check-bundle-size.mjs            check, exit 1 on a budget violation
//   node scripts/check-bundle-size.mjs --update   rewrite bundle-baseline.json from the current build
//
// Budgets are hard limits (exit 1). Growth above `regressionWarnPercent` against the baseline only
// warns: it asks a person to look, it does not block. Raising a budget or updating the baseline is a
// deliberate, reviewed change with a reason in the pull request, never a way to make CI pass.
import { gzipSync } from 'node:zlib'
import { readdirSync, readFileSync, writeFileSync, existsSync } from 'node:fs'
import { join } from 'node:path'

const dist = 'dist'
const kib = (bytes) => bytes / 1024
const budget = JSON.parse(readFileSync('bundle-budget.json', 'utf8'))
const html = readFileSync(join(dist, 'index.html'), 'utf8')

const files = readdirSync(join(dist, 'assets')).map((name) => ({
  name,
  gzip: gzipSync(readFileSync(join(dist, 'assets', name))).length,
}))

const entryNames = new Set([...html.matchAll(/assets\/([^"']+\.js)/g)].map((m) => m[1]))
const entry = files.filter((f) => entryNames.has(f.name))
const routeChunks = files.filter((f) => f.name.endsWith('.js') && !entryNames.has(f.name))
const css = files.filter((f) => f.name.endsWith('.css'))
const sum = (list) => list.reduce((s, f) => s + f.gzip, 0)

// Route chunk names look like HomePage-AbC123.js; strip the content hash for stable keys.
const stable = (name) => name.replace(/-[A-Za-z0-9_-]{8}\.(js|css)$/, '.$1')
const current = {
  entryJs: sum(entry),
  totalJs: sum(entry) + sum(routeChunks),
  css: sum(css),
  routes: Object.fromEntries(routeChunks.map((f) => [stable(f.name), f.gzip])),
}

if (process.argv.includes('--update')) {
  writeFileSync('bundle-baseline.json', JSON.stringify(current, null, 2) + '\n')
  console.log('bundle-baseline.json updated')
  process.exit(0)
}

const failures = []
const warnings = []
const check = (label, value, limitKiB) => {
  const ok = kib(value) <= limitKiB
  console.log(`${ok ? 'ok  ' : 'FAIL'} ${label.padEnd(32)} ${kib(value).toFixed(1).padStart(7)} KiB gzip (budget ${limitKiB} KiB)`)
  if (!ok) failures.push(`${label}: ${kib(value).toFixed(1)} KiB exceeds ${limitKiB} KiB`)
}
check('entry JS', current.entryJs, budget.entryJsKiB)
check('total JS', current.totalJs, budget.totalJsKiB)
check('CSS', current.css, budget.cssKiB)
for (const [name, size] of Object.entries(current.routes)) check(`route chunk ${name}`, size, budget.routeChunkKiB)

if (existsSync('bundle-baseline.json')) {
  const base = JSON.parse(readFileSync('bundle-baseline.json', 'utf8'))
  const compare = (label, now, before) => {
    if (before === undefined) return warnings.push(`${label}: new, no baseline (${kib(now).toFixed(1)} KiB)`)
    const pct = ((now - before) / before) * 100
    console.log(`     vs baseline ${label.padEnd(24)} ${kib(before).toFixed(1)} -> ${kib(now).toFixed(1)} KiB (${pct >= 0 ? '+' : ''}${pct.toFixed(1)}%)`)
    if (pct > budget.regressionWarnPercent) warnings.push(`${label} grew ${pct.toFixed(1)}% against the baseline`)
  }
  compare('entry JS', current.entryJs, base.entryJs)
  compare('CSS', current.css, base.css)
  for (const [name, size] of Object.entries(current.routes)) compare(`route ${name}`, size, base.routes?.[name])
}

for (const w of warnings) console.log(`::warning::${w}`)
for (const f of failures) console.log(`::error::${f}`)
process.exit(failures.length ? 1 : 0)