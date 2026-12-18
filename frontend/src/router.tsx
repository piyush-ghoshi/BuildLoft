import { createBrowserRouter } from 'react-router'

/** Route-based code splitting: each page is loaded on demand. */
export const router = createBrowserRouter([
  {
    path: '/',
    lazy: async () => ({ Component: (await import('./pages/HomePage')).default }),
  },
  {
    path: '*',
    lazy: async () => ({ Component: (await import('./pages/NotFoundPage')).default }),
  },
])
