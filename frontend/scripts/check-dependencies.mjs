// Dependency hygiene for the frontend. Run after `npm ci`.
//   Error:   a dependency listed in package.json that no file in src/ or config imports.
//   Warning: the count of production packages (transitive included) grew against deps-baseline.json.
//   node scripts/check-dependencies.mjs [--update]
import { execSync } from 'node:child_process'
import { readdirSync, readFileSync, writeFileSync, existsSync, statSync } from 'node:fs'
import { join } from 'node:path'

const pkg = JSON.parse(readFileSync('package.json', 'utf8'))

function walk(dir) {
  return readdirSync(dir).flatMap((n) => {
    const p = join(dir, n)
    return statSync(p).isDirectory() ? walk(p) : [p]
  })
}
const sources = [...walk('src'), 'vite.config.ts', 'tsconfig.app.json', 'tsconfig.node.json', 'package.json', '.oxlintrc.json']
  .filter((p) => existsSync(p) && p !== 'package.json')
  .map((p) => readFileSync(p, 'utf8'))
  .join('\n')

// Tools referenced by npm scripts or by name in config rather than imported from source.
const toolUsedByScripts = (name) => Object.values(pkg.scripts).some((s) => s.includes(name.replace(/^@[^/]+\//, '')))
// Packages used through other packages' conventions (types, setup files).
const implicit = new Set(['@types/node', '@types/react', '@types/react-dom', 'jsdom', '@testing-library/jest-dom'])

const problems = []
for (const name of [...Object.keys(pkg.dependencies ?? {}), ...Object.keys(pkg.devDependencies ?? {})]) {
  if (implicit.has(name) || toolUsedByScripts(name)) continue
  if (!sources.includes(`'${name}`) && !sources.includes(`"${name}`)) problems.push(`${name} is listed but not imported anywhere`)
}

// npm ls exits 1 when the tree has problems but still prints JSON; keep going so the unused-dependency check can report.
let lsOutput
try {
  lsOutput = execSync('npm ls --omit=dev --all --json', { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 })
} catch (error) {
  lsOutput = error.stdout
}
const tree = JSON.parse(lsOutput)
const names = new Set()
;(function collect(deps) {
  for (const [n, d] of Object.entries(deps ?? {})) {
    names.add(`${n}@${d.version}`)
    collect(d.dependencies)
  }
})(tree.dependencies)
const count = names.size
console.log(`production packages (transitive included): ${count}`)

if (process.argv.includes('--update')) {
  writeFileSync('deps-baseline.json', JSON.stringify({ productionPackages: count }, null, 2) + '\n')
  console.log('deps-baseline.json updated')
  process.exit(0)
}
if (existsSync('deps-baseline.json')) {
  const base = JSON.parse(readFileSync('deps-baseline.json', 'utf8')).productionPackages
  console.log(`baseline: ${base}`)
  if (count > base) console.log(`::warning::production package count grew from ${base} to ${count}; confirm each new dependency is needed`)
}
for (const p of problems) console.log(`::error::${p}`)
process.exit(problems.length ? 1 : 0)