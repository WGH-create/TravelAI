import { ref } from 'vue'
import { defineStore } from 'pinia'
import { tripsApi } from '@/api/trips'
import type { Trip } from '@/types'

export const useTripStore = defineStore('trip', () => {
  const trips = ref<Trip[]>([])
  const current = ref<Trip | null>(null)
  const loading = ref(false)
  const lastPlan = ref<Record<string, any> | null>(null)

  async function loadTrips() {
    loading.value = true
    try {
      const data = await tripsApi.list({ limit: 50 })
      trips.value = data.items
      return data.items
    } finally {
      loading.value = false
    }
  }

  async function loadTrip(tripId: string) {
    loading.value = true
    try {
      current.value = await tripsApi.get(tripId)
      return current.value
    } finally {
      loading.value = false
    }
  }

  async function removeTrip(tripId: string) {
    await tripsApi.remove(tripId)
    trips.value = trips.value.filter((item) => item.id !== tripId)
    if (current.value?.id === tripId) {
      current.value = null
    }
  }

  function setPlan(plan: Record<string, any> | null) {
    lastPlan.value = plan
  }

  return {
    trips,
    current,
    loading,
    lastPlan,
    loadTrips,
    loadTrip,
    removeTrip,
    setPlan,
  }
})
