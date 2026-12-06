<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowDown, Plus } from '@element-plus/icons-vue'
import {
  api,
  errorMessage,
  type ChangeItem,
  type Project,
  type Release,
  type Version,
} from '../api'
import {
  CHANGE_LABEL,
  CHANGE_TAG,
  STATUS_LABEL,
  STATUS_TAG,
  type ChangeType,
  type ProjectStatus,
} from '../types'
import { formatBytes, formatDateTime, fromRFC3339, toRFC3339 } from '../format'

const route = useRoute()
const router = useRouter()
const projectId = computed(() => String(route.params.id))

const project = ref<Project | null>(null)
const loading = ref(false)
const savingProject = ref(false)

const projectForm = reactive({
  name: '',
  description: '',
  status: 'active' as ProjectStatus,
  repo_url: '',
  sort_order: 0,
})

const versionDialog = ref(false)
const versionEditingId = ref<string | null>(null)
const versionSaving = ref(false)
const versionForm = reactive({ version: '', released_at: '', notes: '' })

const changeDialog = ref(false)
const changeEditingId = ref<string | null>(null)
const changeParentVersion = ref('')
const changeSaving = ref(false)
const changeForm = reactive({ type: 'added' as ChangeType, content: '', sort_order: 0 })

const releaseDialog = ref(false)
const releaseEditingId = ref<string | null>(null)
const releaseParentVersion = ref('')
const releaseSaving = ref(false)
const releaseForm = reactive({
  platform: 'android',
  url: '',
  size_bytes: 0,
  published_at: '',
  notes: '',
})

async function load() {
  loading.value = true
  try {
    const data = await api.getProject(projectId.value)
    project.value = data
    Object.assign(projectForm, {
      name: data.name,
      description: data.description,
      status: data.status,
      repo_url: data.repo_url ?? '',
      sort_order: data.sort_order,
    })
  } catch (err) {
    ElMessage.error(errorMessage(err))
  } finally {
    loading.value = false
  }
}

async function saveProject() {
  if (!projectForm.name.trim()) {
    ElMessage.warning('项目名称不能为空')
    return
  }
  savingProject.value = true
  try {
    await api.updateProject(projectId.value, {
      name: projectForm.name.trim(),
      description: projectForm.description,
      status: projectForm.status,
      repo_url: projectForm.repo_url.trim() || null,
      sort_order: Number(projectForm.sort_order) || 0,
    })
    ElMessage.success('项目已保存')
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err))
  } finally {
    savingProject.value = false
  }
}

// ---------------- 版本 ----------------

function openVersionDialog(version?: Version) {
  versionEditingId.value = version?.id ?? null
  Object.assign(versionForm, {
    version: version?.version ?? '',
    released_at: version ? fromRFC3339(version.released_at) : '',
    notes: version?.notes ?? '',
  })
  versionDialog.value = true
}

async function saveVersion() {
  if (!versionForm.version.trim()) {
    ElMessage.warning('版本号不能为空')
    return
  }
  versionSaving.value = true
  try {
    const payload = {
      version: versionForm.version.trim(),
      released_at: toRFC3339(versionForm.released_at),
      notes: versionForm.notes.trim() || null,
    }
    if (versionEditingId.value) {
      await api.updateVersion(versionEditingId.value, payload)
    } else {
      await api.createVersion({ ...payload, project_id: projectId.value })
    }
    ElMessage.success('版本已保存')
    versionDialog.value = false
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err))
  } finally {
    versionSaving.value = false
  }
}

async function removeVersion(version: Version) {
  try {
    await ElMessageBox.confirm(
      `删除版本 ${version.version} 会级联删除它的变更条目与 Release。确定继续？`,
      '删除版本',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await api.deleteVersion(version.id)
    ElMessage.success('版本已删除')
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err))
  }
}

// ---------------- 变更条目 ----------------

function openChangeDialog(versionId: string, item?: ChangeItem) {
  changeEditingId.value = item?.id ?? null
  changeParentVersion.value = versionId
  Object.assign(changeForm, {
    type: item?.type ?? 'added',
    content: item?.content ?? '',
    sort_order: item?.sort_order ?? 0,
  })
  changeDialog.value = true
}

async function saveChange() {
  if (!changeForm.content.trim()) {
    ElMessage.warning('内容不能为空')
    return
  }
  changeSaving.value = true
  try {
    const payload = {
      type: changeForm.type,
      content: changeForm.content.trim(),
      sort_order: Number(changeForm.sort_order) || 0,
    }
    if (changeEditingId.value) {
      await api.updateChange(changeEditingId.value, payload)
    } else {
      await api.createChange({ ...payload, version_id: changeParentVersion.value })
    }
    ElMessage.success('变更已保存')
    changeDialog.value = false
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err))
  } finally {
    changeSaving.value = false
  }
}

async function removeChange(item: ChangeItem) {
  try {
    await ElMessageBox.confirm('确定删除这条变更？', '删除变更', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await api.deleteChange(item.id)
    ElMessage.success('已删除')
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err))
  }
}

// ---------------- Release ----------------

function openReleaseDialog(versionId: string, rel?: Release) {
  releaseEditingId.value = rel?.id ?? null
  releaseParentVersion.value = versionId
  Object.assign(releaseForm, {
    platform: rel?.platform ?? 'android',
    url: rel?.url ?? '',
    size_bytes: rel?.size_bytes ?? 0,
    published_at: rel ? fromRFC3339(rel.published_at) : '',
    notes: rel?.notes ?? '',
  })
  releaseDialog.value = true
}

async function saveRelease() {
  if (!releaseForm.url.trim()) {
    ElMessage.warning('下载地址不能为空')
    return
  }
  releaseSaving.value = true
  try {
    const payload = {
      platform: releaseForm.platform.trim() || 'android',
      url: releaseForm.url.trim(),
      size_bytes: Number(releaseForm.size_bytes) || 0,
      published_at: toRFC3339(releaseForm.published_at) ?? null,
      notes: releaseForm.notes.trim() || null,
    }
    if (releaseEditingId.value) {
      await api.updateRelease(releaseEditingId.value, payload)
    } else {
      await api.createRelease({ ...payload, version_id: releaseParentVersion.value })
    }
    ElMessage.success('Release 已保存')
    releaseDialog.value = false
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err))
  } finally {
    releaseSaving.value = false
  }
}

async function removeRelease(rel: Release) {
  try {
    await ElMessageBox.confirm('确定删除这个 Release？', '删除 Release', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await api.deleteRelease(rel.id)
    ElMessage.success('已删除')
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err))
  }
}

onMounted(load)
</script>

<template>
  <div class="page" v-loading="loading">
    <el-page-header :icon="ArrowDown" :content="project?.name || '项目详情'" @back="router.back()" />

    <template v-if="project">
      <!-- 基本信息 -->
      <div class="card" style="margin-top: 18px">
        <div class="card-head">
          <span class="card-title">基本信息</span>
          <el-tag :type="STATUS_TAG[projectForm.status]" effect="light" round size="small">
            {{ STATUS_LABEL[projectForm.status] }}
          </el-tag>
          <div class="spacer" />
          <span class="mono">{{ project.id }}</span>
        </div>

        <el-form label-width="92px">
          <el-row :gutter="16">
            <el-col :span="12">
              <el-form-item label="项目名称" required>
                <el-input v-model="projectForm.name" maxlength="80" show-word-limit />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="状态">
                <el-select v-model="projectForm.status" style="width: 100%">
                  <el-option label="活跃" value="active" />
                  <el-option label="维护中" value="maintaining" />
                  <el-option label="归档" value="archived" />
                </el-select>
              </el-form-item>
            </el-col>
          </el-row>

          <el-form-item label="描述">
            <el-input v-model="projectForm.description" type="textarea" :rows="3" maxlength="300" show-word-limit />
          </el-form-item>

          <el-row :gutter="16">
            <el-col :span="16">
              <el-form-item label="仓库地址">
                <el-input v-model="projectForm.repo_url" placeholder="https://github.com/..." />
              </el-form-item>
            </el-col>
            <el-col :span="8">
              <el-form-item label="排序">
                <el-input-number v-model="projectForm.sort_order" :min="0" :max="9999" />
              </el-form-item>
            </el-col>
          </el-row>

          <el-form-item>
            <el-button type="primary" :loading="savingProject" @click="saveProject">保存修改</el-button>
            <span class="card-sub" style="margin-left: 12px">
              最近更新 {{ formatDateTime(project.updated_at) }}
            </span>
          </el-form-item>
        </el-form>
      </div>

      <!-- 版本 -->
      <div class="card">
        <div class="card-head">
          <span class="card-title">版本与更新日志</span>
          <span class="card-sub">共 {{ project.versions.length }} 个版本</span>
          <div class="spacer" />
          <el-button type="primary" :icon="Plus" size="small" @click="openVersionDialog()">新建版本</el-button>
        </div>

        <el-table :data="project.versions" row-key="id">
          <el-table-column type="expand">
            <template #default="{ row }">
              <div class="changes-cell">
                <div class="nested-title">
                  <span>变更条目（{{ row.changes.length }}）</span>
                  <el-button text type="primary" :icon="Plus" size="small" @click="openChangeDialog(row.id)">新增变更</el-button>
                </div>
                <el-table v-if="row.changes.length" :data="row.changes" size="small">
                  <el-table-column label="类型" width="110">
                    <template #default="{ row: change }">
                      <el-tag :type="CHANGE_TAG[change.type as ChangeType]" size="small" effect="light">
                        {{ CHANGE_LABEL[change.type as ChangeType] }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column prop="content" label="内容" min-width="320" />
                  <el-table-column prop="sort_order" label="排序" width="80" />
                  <el-table-column label="操作" width="110" align="right">
                    <template #default="{ row: change }">
                      <div class="row-actions">
                        <el-button text size="small" @click="openChangeDialog(row.id, change)">编辑</el-button>
                        <el-button text type="danger" size="small" @click="removeChange(change)">删除</el-button>
                      </div>
                    </template>
                  </el-table-column>
                </el-table>
                <div v-else class="nested-empty">暂无变更条目</div>

                <div class="nested-title">
                  <span>Release（{{ row.releases.length }}）</span>
                  <el-button text type="primary" :icon="Plus" size="small" @click="openReleaseDialog(row.id)">新增 Release</el-button>
                </div>
                <el-table v-if="row.releases.length" :data="row.releases" size="small">
                  <el-table-column prop="platform" label="平台" width="110" />
                  <el-table-column label="下载地址" min-width="300">
                    <template #default="{ row: rel }">
                      <a class="release-link" :href="rel.url" target="_blank" rel="noreferrer">{{ rel.url }}</a>
                    </template>
                  </el-table-column>
                  <el-table-column label="大小" width="100">
                    <template #default="{ row: rel }">{{ formatBytes(rel.size_bytes) }}</template>
                  </el-table-column>
                  <el-table-column label="发布时间" width="160">
                    <template #default="{ row: rel }">
                      <span class="card-sub">{{ formatDateTime(rel.published_at) }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column label="操作" width="110" align="right">
                    <template #default="{ row: rel }">
                      <div class="row-actions">
                        <el-button text size="small" @click="openReleaseDialog(row.id, rel)">编辑</el-button>
                        <el-button text type="danger" size="small" @click="removeRelease(rel)">删除</el-button>
                      </div>
                    </template>
                  </el-table-column>
                </el-table>
                <div v-else class="nested-empty">暂无 Release</div>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="版本" width="140">
            <template #default="{ row }">
              <span style="font-weight: 600">{{ row.version }}</span>
            </template>
          </el-table-column>

          <el-table-column label="发布时间" width="170">
            <template #default="{ row }">
              <span class="card-sub">{{ formatDateTime(row.released_at) }}</span>
            </template>
          </el-table-column>

          <el-table-column label="备注" min-width="240">
            <template #default="{ row }">
              <span class="card-sub">{{ row.notes || '—' }}</span>
            </template>
          </el-table-column>

          <el-table-column label="内容" width="150">
            <template #default="{ row }">
              <span class="card-sub">{{ row.changes.length }} 变更 · {{ row.releases.length }} Release</span>
            </template>
          </el-table-column>

          <el-table-column label="操作" width="110" align="right">
            <template #default="{ row }">
              <div class="row-actions">
                <el-button text size="small" @click="openVersionDialog(row)">编辑</el-button>
                <el-button text type="danger" size="small" @click="removeVersion(row)">删除</el-button>
              </div>
            </template>
          </el-table-column>
        </el-table>

        <el-empty v-if="!project.versions.length" description="还没有版本，先新建一个" />
      </div>
    </template>

    <!-- 版本弹窗 -->
    <el-dialog v-model="versionDialog" :title="versionEditingId ? '编辑版本' : '新建版本'" width="480px">
      <el-form label-width="86px">
        <el-form-item label="版本号" required>
          <el-input v-model="versionForm.version" placeholder="1.2.0" />
        </el-form-item>
        <el-form-item label="发布时间">
          <el-date-picker
            v-model="versionForm.released_at"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="留空则使用当前时间"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="versionForm.notes" type="textarea" :rows="3" maxlength="300" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="versionDialog = false">取消</el-button>
        <el-button type="primary" :loading="versionSaving" @click="saveVersion">保存</el-button>
      </template>
    </el-dialog>

    <!-- 变更弹窗 -->
    <el-dialog v-model="changeDialog" :title="changeEditingId ? '编辑变更' : '新增变更'" width="480px">
      <el-form label-width="86px">
        <el-form-item label="类型">
          <el-select v-model="changeForm.type" style="width: 100%">
            <el-option label="Added" value="added" />
            <el-option label="Changed" value="changed" />
            <el-option label="Fixed" value="fixed" />
            <el-option label="Removed" value="removed" />
          </el-select>
        </el-form-item>
        <el-form-item label="内容" required>
          <el-input v-model="changeForm.content" type="textarea" :rows="3" maxlength="300" show-word-limit />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="changeForm.sort_order" :min="0" :max="999" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="changeDialog = false">取消</el-button>
        <el-button type="primary" :loading="changeSaving" @click="saveChange">保存</el-button>
      </template>
    </el-dialog>

    <!-- Release 弹窗 -->
    <el-dialog v-model="releaseDialog" :title="releaseEditingId ? '编辑 Release' : '新增 Release'" width="520px">
      <el-form label-width="86px">
        <el-form-item label="平台">
          <el-input v-model="releaseForm.platform" placeholder="android" />
        </el-form-item>
        <el-form-item label="下载地址" required>
          <el-input v-model="releaseForm.url" placeholder="https://github.com/.../app-debug.apk" />
        </el-form-item>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-form-item label="字节数">
              <el-input-number v-model="releaseForm.size_bytes" :min="0" :step="1024" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="发布时间">
              <el-date-picker
                v-model="releaseForm.published_at"
                type="datetime"
                value-format="YYYY-MM-DDTHH:mm:ss"
                style="width: 100%"
              />
            </el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="备注">
          <el-input v-model="releaseForm.notes" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="releaseDialog = false">取消</el-button>
        <el-button type="primary" :loading="releaseSaving" @click="saveRelease">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
