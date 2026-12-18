// Prints the median of key metrics across the Lighthouse runs in a results directory.
// Usage: node perf/scripts/summarize-lighthouse.mjs perf-results/lighthouse-mobile [...more dirs]
// Reads only the *.report.json files written by `lhci autorun` (upload.target = filesystem).
import { readdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'

const metrics = [
  ['performance score', (l) => l.categories.performance.score * 100, ''],
  ['FCP', (l) => l.audits['first-contentful-paint'].numericValue, 'ms'],
  ['LCP', (l) => l.audits['largest-contentful-paint'].numericValue, 'ms'],
  ['TBT (lab proxy for INP)', (l) => l.audits['total-blocking-time'].numericValue, 'ms'],
  ['CLS', (l) => l.audits['cumulative-layout-shift'].numericValue, ''],
  ['Speed Index', (l) => l.audits['speed-index'].numericValue, 'ms'],
  ['transfer size', (l) => l.audits['total-byte-weight'].numericValue / 1024, 'KiB'],
  ['accessibility score', (l) => l.categories.accessibility.score * 100, ''],
  ['best-practices score', (l) => l.categories['best-practices'].score * 100, ''],
  ['seo score', (l) => l.categories.seo.score * 100, ''],
]

const median = (values) => {
  const s = [...values].sort((a, b) => a - b)
  return s[Math.floor((s.length - 1) / 2)]
}

for (const dir of process.argv.slice(2)) {
  const files = readdirSync(dir).filter((f) => /\.report\.json$/.test(f))
  const runs = files.map((f) => JSON.parse(readFileSync(join(dir, f), 'utf8')))
  const first = runs[0]
  console.log(`\n## ${dir} (${runs.length} runs, ${first.configSettings.formFactor}, throttling ${first.configSettings.throttlingMethod}, Lighthouse ${first.lighthouseVersion})`)
  const t = first.configSettings.throttling
  console.log(`   rtt=${t.rttMs}ms throughput=${t.throughputKbps}kbps cpuSlowdown=${t.cpuSlowdownMultiplier}x`)
  for (const [name, get, unit] of metrics) {
    const values = runs.map(get)
    const fmt = (v) => (name === 'CLS' ? v.toFixed(3) : v.toFixed(unit === '' ? 0 : 0))
    console.log(`   ${name.padEnd(26)} median ${fmt(median(values)).padStart(6)} ${unit}  (min ${fmt(Math.min(...values))}, max ${fmt(Math.max(...values))})`)
  }
  const failing = Object.values(first.audits)
    .filter((a) => a.score !== null && a.score < 0.9 && a.scoreDisplayMode !== 'informative' && a.scoreDisplayMode !== 'notApplicable')
    .map((a) => `${a.id} (${(a.score * 100).toFixed(0)})`)
  console.log(`   audits below 90 in run 1: ${failing.join(', ') || 'none'}`)
}
