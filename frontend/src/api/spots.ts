/**
 * 景点 API
 */
import { request } from './index'
import type { CityStat, Spot } from '@/types'

export const spotsApi = {
  list: (params?: {
    city?: string
    category?: string
    keyword?: string
    limit?: number
    offset?: number
  }) => request.get<Spot[]>('/api/v1/spots', params),

  cities: () => request.get<CityStat[]>('/api/v1/spots/cities'),

  recommend: (city: string, style = 'relaxed', limit = 10) =>
    request.get<Spot[]>('/api/v1/spots/recommend', { city, style, limit }),

  detail: (spotId: string) => request.get<Spot>(`/api/v1/spots/${spotId}`),
}
