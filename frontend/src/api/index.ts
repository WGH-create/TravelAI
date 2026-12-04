import axios, { type AxiosError, type AxiosRequestConfig } from 'axios'
import { Message } from '@arco-design/web-vue'

export const TOKEN_KEY = 'travelai_token'
export const API_BASE = import.meta.env.VITE_API_BASE || ''

const instance = axios.create({
  baseURL: API_BASE,
  timeout: 180000,
})

instance.interceptors.request.use((config) => {
  const token = localStorage.getItem(TOKEN_KEY)
  if (token) {
    config.headers = config.headers || {}
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

function formatError(error: AxiosError): string {
  const detail = (error.response?.data as any)?.detail
  if (Array.isArray(detail)) {
    return detail.map((item: any) => item?.msg || String(item)).join('；')
  }
  if (typeof detail === 'string' && detail) {
    return detail
  }
  if (error.response?.status === 401) {
    return '登录状态已失效，请重新登录'
  }
  if (error.code === 'ECONNABORTED') {
    return '请求超时，请稍后重试'
  }
  return error.message || '请求失败'
}

instance.interceptors.response.use(
  (response) => response.data,
  (error: AxiosError) => {
    if (error.response?.status === 401) {
      localStorage.removeItem(TOKEN_KEY)
      window.dispatchEvent(new CustomEvent('travelai:unauthorized'))
    }
    const text = formatError(error)
    Message.error(text)
    return Promise.reject(new Error(text))
  },
)

export const request = {
  get<T>(url: string, params?: Record<string, any>, config?: AxiosRequestConfig) {
    return instance.get(url, { params, ...config }) as unknown as Promise<T>
  },
  post<T>(url: string, data?: any, config?: AxiosRequestConfig) {
    return instance.post(url, data, config) as unknown as Promise<T>
  },
  patch<T>(url: string, data?: any, config?: AxiosRequestConfig) {
    return instance.patch(url, data, config) as unknown as Promise<T>
  },
  delete<T>(url: string, config?: AxiosRequestConfig) {
    return instance.delete(url, config) as unknown as Promise<T>
  },
}

export default request
