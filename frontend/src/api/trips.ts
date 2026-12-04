/**
 * 行程 API
 */
import { request } from './index'
import type { ItineraryDay, Trip, TripCreatePayload, TripList } from '@/types'

export const tripsApi = {
  list: (params?: { status?: string; limit?: number; offset?: number }) =>
    request.get<TripList>('/api/v1/trips', params),

  create: (data: TripCreatePayload) =>
    request.post<Trip>('/api/v1/trips', data),

  get: (tripId: string) => request.get<Trip>(`/api/v1/trips/${tripId}`),

  update: (tripId: string, data: Partial<TripCreatePayload> & { status?: string }) =>
    request.patch<Trip>(`/api/v1/trips/${tripId}`, data),

  remove: (tripId: string) => request.delete<{ message: string }>(`/api/v1/trips/${tripId}`),

  generate: (tripId: string, extraRequirements?: string) =>
    request.post<{ trip: Trip; message: string; suggested_actions: string[] }>(
      `/api/v1/trips/${tripId}/generate`,
      { extra_requirements: extraRequirements || null },
    ),

  importPlan: (plan: Record<string, any>) =>
    request.post<Trip>('/api/v1/trips/import', { plan }),

  days: (tripId: string) => request.get<ItineraryDay[]>(`/api/v1/trips/${tripId}/days`),
}
