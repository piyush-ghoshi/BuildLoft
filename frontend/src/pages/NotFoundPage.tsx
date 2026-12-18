import { Link } from 'react-router'

export default function NotFoundPage() {
  return (
    <main className="mx-auto max-w-3xl p-page">
      <h1 className="text-2xl font-semibold">Page not found</h1>
      <p className="mt-2 text-fg-muted">This page does not exist or is not available.</p>
      <Link to="/" className="mt-4 inline-block text-brand underline">
        Back to home
      </Link>
    </main>
  )
}
