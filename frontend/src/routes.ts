import { type ComponentType, lazy } from 'react'
import { matchPath } from 'react-router'

// Route table and preloading. Kept out of router.tsx so that file only exports components.
//
// Route-based code splitting: each page is its own chunk. The chunk for the page being opened is
// fetched BEFORE the first render (preloadCurrentRoute) and rendered directly. React.lazy always
// suspends on first render, even for an already loaded module, which paints a loading fallback
// first: that measured +1.0 s LCP (mobile profile) and +3.3 s (slow-network profile).
export interface Page {
  path: string
  load: () => Promise<{ default: ComponentType }>
  Lazy: ComponentType
  Loaded?: ComponentType
}

const define = (path: string, load: Page['load']): Page => ({ path, load, Lazy: lazy(load) })

// Order matters: the first matching path wins, so the catch-all stays last.
export const pages: Page[] = [
  define('/', () => import('./pages/HomePage')),
  define('*', () => import('./pages/NotFoundPage')),
]

/** Loads the chunk for `pathname` so the first render needs no fallback. Never rejects. */
export async function preloadCurrentRoute(pathname: string): Promise<void> {
  const page = pages.find((p) => matchPath(p.path, pathname))
  if (!page) return
  try {
    page.Loaded = (await page.load()).default
  } catch {
    // Network failure: render anyway. React.lazy retries the import and shows the fallback.
  }
}