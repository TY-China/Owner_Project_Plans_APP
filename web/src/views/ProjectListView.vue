<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { api, errorMessage, type Project, type ProjectInput } from '../api'
import { STATUS_LABEL, STATUS_TAG, type ProjectStatus } from '../types'
import { formatDateTime } from '../format'

const router = useRouter()

const projects = ref<Project[]>([])
const loading = ref(false)
const syncing = ref(false)

const dialogVisible = ref(false)
const saving = ref(false)
const editingId = ref<string | null>(null)
const form = reactive({
  name: '',
  description: '',
  status: 'active' as ProjectStatus,
  repo_url: '',
  sort_order: 0,
})

async function load() {
  loading.value = true
  try {
    projects.value = await api.listProjects()
  } catch (err) {
    ElMessage.error(errorMessage(err))
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editingId.value = null
  Object.assign(form, { name: '', description: '', status: 'active', repo_url: '', sort_order: projects.value.length })
  dialogVisible.value = true
}

function openEdit(row: Project) {
  editingId.value = row.id
  Object.assign(form, {
    name: row.name,
    description: row.description,
    status: row.status,
    repo_url: row.repo_url ?? '',
    sort_order: row.sort_order,
  })
  dialogVisible.value = true
}

async function save() {
  if (!form.name.trim()) {
    ElMessage.warning('项目名称不能为空')
    return
  }
  const payload: ProjectInput = {
    name: form.name.trim(),
    description: form.description,
    status: form.status,
    repo_url: form.repo_url.trim() || null,
    sort_order: Number(form.sort_order) || 0,
  }

  saving.value = true
  try {
    if (editingId.value) {
      await api.updateProject(editingId.value, payload)
      ElMessage.success('已更新')
    } else {
      await api.createProject(payload)
      ElMessage.success('已创建')
    }
    dialogVisible.value = false
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err))
  } finally {
    saving.value = false
  }
}

async function remove(row: Project) {
  try {
    await ElMessageBox.confirm(
      `删除「${row.name}」会级联删除它的所有版本、变更与 Release，且会同步到 Supabase。确定继续？`,
      '删除项目',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await api.deleteProject(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err))
  }
}

async function runSync() {
  syncing.value = true
  try {
    const res = await api.sync()
    ElMessage.success(`同步完成：${JSON.stringify(res.counts)}`)
    await load()
  } catch (err) {
    ElMessage.error(errorMessage(err))
  } finally {
    syncing.value = false
  }
}

function openDetail(id: string) {
  router.push({ name: 'project-detail', params: { id } })
}

onMounted(load)
</script>

<template>
  <div class="page">
    <h2 class="page-title">
      项目列表
      <el-tag size="small" round type="info">{{ projects.length }}</el-tag>
    </h2>
    <p class="page-desc">
      读接口只查后端 SQLite 缓存；写操作会先写 Supabase，成功后刷新缓存并广播 SSE。
    </p>

    <div class="toolbar">
      <el-button type="primary" :icon="Plus" @click="openCreate">新建项目</el-button>
      <el-button :loading="syncing" @click="runSync">立即同步</el-button>
      <el-button :loading="loading" @click="load">刷新</el-button>
      <div class="spacer" />
      <span class="mono">GET /api/projects</span>
    </div>

    <div class="card" v-loading="loading">
      <el-table :data="projects" row-key="id" @row-click="(row: Project) => openDetail(row.id)">
        <el-table-column label="项目" min-width="260">
          <template #default="{ row }">
            <div style="font-weight: 600">{{ row.name }}</div>
            <div class="card-sub">{{ row.description || '—' }}</div>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="STATUS_TAG[row.status as ProjectStatus]" effect="light" round>
              {{ STATUS_LABEL[row.status as ProjectStatus] }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="版本" width="150">
          <template #default="{ row }">
            <span v-if="row.versions.length">{{ row.versions[0].version }}</span>
            <span v-else class="card-sub">暂无</span>
            <span class="card-sub"> · {{ row.versions.length }} 个</span>
          </template>
        </el-table-column>

        <el-table-column prop="sort_order" label="排序" width="80" />

        <el-table-column label="更新时间" width="170">
          <template #default="{ row }">
            <span class="card-sub">{{ formatDateTime(row.updated_at) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="160" align="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button text type="primary" @click.stop="openDetail(row.id)">详情</el-button>
              <el-button text @click.stop="openEdit(row)">编辑</el-button>
              <el-button text type="danger" @click.stop="remove(row)">删除</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <el-empty v-if="!loading && !projects.length" description="还没有项目，点「新建项目」开始" />
    </div>

    <el-dialog v-model="dialogVisible" :title="editingId ? '编辑项目' : '新建项目'" width="520px">
      <el-form label-width="92px">
        <el-form-item label="项目名称" required>
          <el-input v-model="form.name" maxlength="80" show-word-limit />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="form.description" type="textarea" :rows="3" maxlength="300" show-word-limit />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="form.status" style="width: 100%">
            <el-option label="活跃" value="active" />
            <el-option label="维护中" value="maintaining" />
            <el-option label="归档" value="archived" />
          </el-select>
        </el-form-item>
        <el-form-item label="仓库地址">
          <el-input v-model="form.repo_url" placeholder="https://github.com/...（可留空）" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sort_order" :min="0" :max="9999" />
          <span class="card-sub" style="margin-left: 10px">数字越小越靠前</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
