export interface User {
  id: string
  username: string
  email: string
  avatar_url?: string | null
  preferences: Record<string, any>
  risk_level: string
  created_at: string
}

export interface WeatherDay {
  date: string
  weekday: string
  weather: string
  icon: string
  temp_high: number
  temp_low: number
  wind?: string
  pm25?: number
}

export interface WeatherInfo {
  city: string
  forecasts: WeatherDay[]
  tips: string
  source?: string
  provider?: string
}

export interface ItinerarySpot {
  id: string
  spot_id: string
  order_index: number
  start_time?: string | null
  end_time?: string | null
  duration_minutes: number
  transport_to_next?: string | null
  estimated_cost: number
  notes?: string | null
  name?: string | null
  category?: string | null
  address?: string | null
  latitude?: number | null
  longitude?: number | null
  rating?: number | null
}

export interface ItineraryDay {
  id: string
  day_number: number
  date: string
  theme?: string | null
  summary?: string | null
  weather_info?: WeatherDay | null
  spots: ItinerarySpot[]
}

export interface Trip {
  id: string
  title: string
  destination: string
  start_date: string
  end_date: string
  budget: number
  travelers: number
  status: string
  requirements: Record<string, any>
  generated_plan?: Record<string, any> | null
  created_at: string
  updated_at: string
  days: ItineraryDay[]
}

export interface TripList {
  items: Trip[]
  total: number
}

export interface TripCreatePayload {
  title: string
  destination: string
  start_date: string
  end_date: string
  budget: number
  travelers: number
  requirements?: Record<string, any>
}

export interface AgentItinerary {
  content: string
  spots_used: string[]
  plan?: Record<string, any>
}

export interface RagSpot {
  id: string
  name: string
  category?: string | null
  rating?: number | null
  relevance_score?: number | null
  source?: string | null
}

export interface RagGuide {
  title: string
  source?: string
  snippet?: string
}

export interface RagTrace {
  query: string
  city?: string
  store?: string
  embedding?: string
  embedding_model?: string
  poi_source?: string | null
  spot_count: number
  spots: RagSpot[]
  guide_count: number
  guides: RagGuide[]
}

export interface AgentResponse {
  message: string
  intent?: string
  suggested_actions: string[]
  itinerary?: AgentItinerary | null
  weather_info?: WeatherInfo | null
  rag?: RagTrace | null
}

export interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  timestamp: string
  metadata?: Record<string, any>
  weather_info?: WeatherInfo | null
  itinerary?: AgentItinerary | null
  suggested_actions?: string[]
  rag?: RagTrace | null
}

export interface ChatHistory {
  messages: ChatMessage[]
  total: number
  has_more: boolean
}

export interface Spot {
  id: string
  name: string
  name_en?: string | null
  city: string
  country: string
  category: string
  latitude?: number | null
  longitude?: number | null
  address?: string | null
  description?: string | null
  ticket_info?: Record<string, any>
  rating?: number
  review_count?: number
  recommend_duration?: number
  tags?: string[]
  images?: string[]
  opening_hours?: Record<string, any>
  best_season?: string[]
}

export interface CityStat {
  city: string
  country: string
  spot_count: number
}

export interface TokenResponse {
  access_token: string
  token_type: string
  user: User
}
