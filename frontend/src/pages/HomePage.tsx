import { StatusMessage } from '../components/StatusMessage'
import { useFeatureFlags } from '../api/features'
import { Button } from '../components/Button'

export default function HomePage() {
  const features = useFeatureFlags()

  return (
    <main className="mx-auto max-w-3xl p-page">
      <h1 className="text-3xl font-semibold">BuildLoft</h1>
      <p className="mt-2 text-fg-muted">Publish technical projects, get feedback, get discovered.</p>

      <section className="mt-8" aria-labelledby="status-heading">
        <h2 id="status-heading" className="text-lg font-medium">
          Platform status
        </h2>
        <div className="mt-3">
          {features.isPending && <StatusMessage tone="loading">Loading…</StatusMessage>}
          {features.isError && (
            <div className="space-y-3">
              <StatusMessage tone="error">{features.error.message}</StatusMessage>
              <Button variant="secondary" onClick={() => void features.refetch()}>
                Try again
              </Button>
            </div>
          )}
          {features.isSuccess && (
            <StatusMessage tone="empty">
              Backend reachable. AI analyzer: {features.data.aiAnalyzer ? 'on' : 'off'}.
            </StatusMessage>
          )}
        </div>
      </section>
    </main>
  )
}
