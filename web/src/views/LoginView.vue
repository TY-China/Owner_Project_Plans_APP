<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api, errorMessage, setToken } from '../api'

const router = useRouter()
const form = reactive({ username: '', password: '' })
const loading = ref(false)
const error = ref('')

async function submit() {
  if (!form.username || !form.password) {
    error.value = '请输入用户名和密码'
    return
  }
  loading.value = true
  error.value = ''
  try {
    const resp = await api.login(form.username, form.password)
    setToken(resp.token)
    ElMessage.success(`欢迎回来，${resp.user}`)
    router.replace({ name: 'projects' })
  } catch (err) {
    error.value = errorMessage(err)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-card">
    <div class="login-head">
      <div class="login-mark">OP</div>
      <h1>Owner Plans 管理端</h1>
      <p>登录后可维护项目、版本与更新日志</p>
    </div>

    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon style="margin-bottom: 16px" />

    <el-form label-position="top" @submit.prevent="submit">
      <el-form-item label="用户名">
        <el-input v-model="form.username" autocomplete="username" placeholder="ADMIN_USER" />
      </el-form-item>
      <el-form-item label="密码">
        <el-input
          v-model="form.password"
          type="password"
          show-password
          autocomplete="current-password"
          placeholder="登录密码"
          @keyup.enter="submit"
        />
      </el-form-item>
      <el-button type="primary" :loading="loading" style="width: 100%; margin-top: 6px" @click="submit">
        登录
      </el-button>
    </el-form>

    <p class="mono" style="text-align: center; margin-top: 18px">POST /api/auth/login</p>
  </div>
</template>
