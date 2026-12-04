/**
 * 认证 API
 */
import { request } from './index'
import type { TokenResponse, User } from '@/types'

export const authApi = {
  register: (data: { username: string; email: string; password: string }) =>
    request.post<TokenResponse>('/api/v1/auth/register', data),

  login: (data: { username: string; password: string }) =>
    request.post<TokenResponse>('/api/v1/auth/login', data),

  me: () => request.get<User>('/api/v1/auth/me'),

  updateMe: (data: {
    avatar_url?: string
    preferences?: Record<string, any>
    risk_level?: string
  }) => request.patch<User>('/api/v1/auth/me', data),
}
