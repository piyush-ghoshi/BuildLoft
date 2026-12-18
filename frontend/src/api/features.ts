import { useQuery } from '@tanstack/react-query'
import { getJson } from './client'

export interface FeatureFlags {
  aiAnalyzer: boolean
  emailNotifications: boolean
}

export function useFeatureFlags() {
  return useQuery({
    queryKey: ['features'],
    queryFn: ({ signal }) => getJson<FeatureFlags>('/api/v1/features', signal),
    staleTime: 5 * 60 * 1000,
  })
}
