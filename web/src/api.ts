import axios, { AxiosError } from 'axios'
import type { ChangeItem, LoginResponse, Project, Release, Version } from './types'

const TOKEN_KEY = 'ownerplans.token'

export const getToken = (): string => localStorage.getItem(TOKEN_KEY) ?? ''
export const setToken = (token: string): void => localStorage.setItem(TOKEN_KEY, token)
export const clearToken = (): void => localStorage.removeItem(TOKEN_KEY)

const http = axios.create({ baseURL: '/api', timeout: 20000 })

http.interceptors.request.use((config) => {
  const token = getToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(
  (resp) => resp,
  (err: AxiosError) => {
    if (err.response?.status === 401 && location.pathname !== '/login') {
      clearToken()
      location.assign('/login')
    }
    return Promise.reject(err)
  },
)

// 后端把 Supabase 的 4xx 原文放在 detail 里，直接透出来比“请求失败”有用得多。
export function errorMessage(err: unknown): string {
  const ax = err as AxiosError<{ error?: string; detail?: string }>
  const data = ax.response?.data
  if (data?.error) {
    return data.detail ? `${data.error}：${data.detail}` : data.error
  }
  if (ax.message) return ax.message
  return '未知错误'
}

export interface ProjectInput {
  name?: string
  description?: string
  status?: string
  repo_url?: string | null
  sort_order?: number
}

export interface VersionInput {
  project_id?: string
  version?: string
  released_at?: string
  notes?: string | null
}

export interface ChangeInput {
  version_id?: string
  type?: string
  content?: string
  sort_order?: number
}

export interface ReleaseInput {
  version_id?: string
  platform?: string
  url?: string
  size_bytes?: number
  notes?: string | null
  published_at?: string | null
}

export const api = {
  async login(username: string, password: string): Promise<LoginResponse> {
    const { data } = await http.post<LoginResponse>('/auth/login', { username, password })
    return data
  },

  async listProjects(): Promise<Project[]> {
    const { data } = await http.get<Project[]>('/projects')
    return data
  },

  async getProject(id: string): Promise<Project> {
    const { data } = await http.get<Project>(`/projects/${id}`)
    return data
  },

  async createProject(input: ProjectInput): Promise<Project> {
    const { data } = await http.post<Project>('/projects', input)
    return data
  },

  async updateProject(id: string, input: ProjectInput): Promise<Project> {
    const { data } = await http.put<Project>(`/projects/${id}`, input)
    return data
  },

  async deleteProject(id: string): Promise<void> {
    await http.delete(`/projects/${id}`)
  },

  async createVersion(input: VersionInput): Promise<Version> {
    const { data } = await http.post<Version>('/versions', input)
    return data
  },

  async updateVersion(id: string, input: VersionInput): Promise<Version> {
    const { data } = await http.put<Version>(`/versions/${id}`, input)
    return data
  },

  async deleteVersion(id: string): Promise<void> {
    await http.delete(`/versions/${id}`)
  },

  async createChange(input: ChangeInput): Promise<ChangeItem> {
    const { data } = await http.post<ChangeItem>('/changes', input)
    return data
  },

  async updateChange(id: string, input: ChangeInput): Promise<ChangeItem> {
    const { data } = await http.put<ChangeItem>(`/changes/${id}`, input)
    return data
  },

  async deleteChange(id: string): Promise<void> {
    await http.delete(`/changes/${id}`)
  },

  async createRelease(input: ReleaseInput): Promise<Release> {
    const { data } = await http.post<Release>('/releases', input)
    return data
  },

  async updateRelease(id: string, input: ReleaseInput): Promise<Release> {
    const { data } = await http.put<Release>(`/releases/${id}`, input)
    return data
  },

  async deleteRelease(id: string): Promise<void> {
    await http.delete(`/releases/${id}`)
  },

  async sync(): Promise<{ status: string; counts: Record<string, number> }> {
    const { data } = await http.post('/admin/sync')
    return data
  },
}

export type { ChangeItem, Project, Release, Version }
