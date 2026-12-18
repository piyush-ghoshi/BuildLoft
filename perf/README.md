# Performance tooling

Lab performance checks for BuildLoft. Results and how to read them: [docs/engineering/performance-baseline.md](../docs/engineering/performance-baseline.md).

| Path | Purpose |
|---|---|
| `lighthouse/lighthouserc.*.json` | Lighthouse CI configs: mobile (simulated slow 4G), slow network, desktop. Each holds its own assertions (CI gates). |
| `k6/smoke.js` | k6 smoke and concurrency test. Thresholds are the product targets. |
| `scripts/Measure-Backend.ps1` | Windows: measures cold start, memory, CPU and k6 results of the packaged jar. |
| `scripts/summarize-lighthouse.mjs` | Prints medians from Lighthouse reports. |

Only run these against your own local or staging instance, never a third party or production. Output goes to `perf-results/` (git-ignored). `perf/` has its own `package.json` and lockfile so test tooling never ships with the app.
