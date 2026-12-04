import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { authApi } from '@/api/auth'
import { TOKEN_KEY } from '@/api/index'
import { useChatStore } from '@/stores/chat'
import type { User } from '@/types'

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string>(localStorage.getItem(TOKEN_KEY) || '')
  const user = ref<User | null>(null)
  const loading = ref(false)
  const loginOpen = ref(false)

  const isLoggedIn = computed(() => Boolean(token.value))

  function setToken(value: string) {
    token.value = value
    if (value) {
      localStorage.setItem(TOKEN_KEY, value)
    } else {
      localStorage.removeItem(TOKEN_KEY)
    }
  }

  function applySession(accessToken: string, profile: User) {
    setToken(accessToken)
    user.value = profile
  }

  async function login(username: string, password: string) {
    loading.value = true
    try {
      const data = await authApi.login({ username, password })
      applySession(data.access_token, data.user)
      loginOpen.value = false
      return data.user
    } finally {
      loading.value = false
    }
  }

  async function register(username: string, email: string, password: string) {
    loading.value = true
    try {
      const data = await authApi.register({ username, email, password })
      applySession(data.access_token, data.user)
      loginOpen.value = false
      return data.user
    } finally {
      loading.value = false
    }
  }

  async function fetchMe() {
    if (!token.value) return null
    try {
      user.value = await authApi.me()
      return user.value
    } catch (error) {
      logout()
      return null
    }
  }

  function logout() {
    setToken('')
    user.value = null
    useChatStore().reset()
  }

  function openLogin() {
    loginOpen.value = true
  }

  function closeLogin() {
    loginOpen.value = false
  }

  return {
    token,
    user,
    loading,
    loginOpen,
    isLoggedIn,
    login,
    register,
    fetchMe,
    logout,
    openLogin,
    closeLogin,
    setToken,
  }
})
