import { Suspense } from 'react'
import { BrowserRouter, Route, Routes } from 'react-router'
import { StatusMessage } from './components/StatusMessage'
import { pages } from './routes'

// Declarative routing instead of createBrowserRouter: the data-router API added about 34 KiB
// (gzip) to the entry bundle in the Task 2c measurement and we do not use loaders or actions,
// because server state lives in TanStack Query. See docs/engineering/performance-baseline.md.
export function AppRoutes() {
  return (
    <BrowserRouter>
      <Suspense
        fallback={
          <main className="mx-auto max-w-3xl p-page">
            <StatusMessage tone="loading">Loading…</StatusMessage>
          </main>
        }
      >
        <Routes>
          {pages.map((page) => {
            const Component = page.Loaded ?? page.Lazy
            return <Route key={page.path} path={page.path} element={<Component />} />
          })}
        </Routes>
      </Suspense>
    </BrowserRouter>
  )
}