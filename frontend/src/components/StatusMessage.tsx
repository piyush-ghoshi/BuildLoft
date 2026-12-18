import type { ReactNode } from 'react'

type Tone = 'loading' | 'error' | 'empty'

interface StatusMessageProps {
  tone: Tone
  children: ReactNode
}

/** One accessible place for loading, error and empty states. */
export function StatusMessage({ tone, children }: StatusMessageProps) {
  const base = 'rounded-card border p-4 text-sm'
  if (tone === 'error') {
    return (
      <div role="alert" className={`${base} border-danger bg-danger-surface text-danger`}>
        {children}
      </div>
    )
  }
  return (
    <div role="status" aria-live="polite" className={`${base} border-border bg-surface-muted text-fg-muted`}>
      {children}
    </div>
  )
}
