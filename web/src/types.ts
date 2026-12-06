export type ProjectStatus = 'active' | 'maintaining' | 'archived'
export type ChangeType = 'added' | 'changed' | 'fixed' | 'removed'

export interface ChangeItem {
  id: string
  version_id: string
  type: ChangeType
  content: string
  sort_order: number
  updated_at: string
}

export interface Release {
  id: string
  version_id: string
  platform: string
  url: string
  size_bytes: number
  notes: string | null
  published_at: string | null
  updated_at: string
}

export interface Version {
  id: string
  project_id: string
  version: string
  released_at: string
  notes: string | null
  updated_at: string
  changes: ChangeItem[]
  releases: Release[]
}

export interface Project {
  id: string
  name: string
  description: string
  status: ProjectStatus
  repo_url: string | null
  sort_order: number
  updated_at: string
  versions: Version[]
}

export interface LoginResponse {
  token: string
  expires_at: string
  user: string
}

export const STATUS_LABEL: Record<ProjectStatus, string> = {
  active: '活跃',
  maintaining: '维护中',
  archived: '归档',
}

export const STATUS_TAG: Record<ProjectStatus, 'success' | 'warning' | 'info'> = {
  active: 'success',
  maintaining: 'warning',
  archived: 'info',
}

export const CHANGE_LABEL: Record<ChangeType, string> = {
  added: 'Added',
  changed: 'Changed',
  fixed: 'Fixed',
  removed: 'Removed',
}

export const CHANGE_TAG: Record<ChangeType, 'success' | 'primary' | 'warning' | 'danger'> = {
  added: 'success',
  changed: 'primary',
  fixed: 'warning',
  removed: 'danger',
}
